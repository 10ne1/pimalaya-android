package org.pimalaya.mail;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.pimalaya.R;
import org.pimalaya.client.ComposeDraft;
import org.pimalaya.client.Derived;
import org.pimalaya.client.Flags;
import org.pimalaya.client.PimdirSql;
import org.pimalaya.client.ReopenedDraft;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirSummary;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.List;
import java.util.Locale;

/**
 * The drafts of the accounts' mailboxes, as the composer saves and reads them.
 *
 * <p>A draft is a message of the store like any other: listed at once, with no
 * network too, and filed on its server by the next sync. A message never
 * changes, so saving one again stages a new message, then the removal of the
 * version before.
 */
final class MailDrafts {
    private final Context context;

    private final MailParts parts;

    MailDrafts(Context context, MailParts parts) {
        this.context = context;
        this.parts = parts;
    }

    /** Whether an account names a mailbox to keep its drafts in. */
    boolean keeps(String email) {
        return parts.mail().draftsOf(email) != null;
    }

    /**
     * Saves the message as its writer asked, in place of the version the
     * drafts hold, which is enough as it is when an autosave stored this very
     * text.
     */
    void save(MessageCompose.Prefill message) throws JSONException {
        if (message.stored && held(message) != null) {
            message.savedAt = message.autosavedAt;
        } else {
            store(message);
            message.savedAt = System.currentTimeMillis();
        }
        message.savedByHand();
    }

    /**
     * Saves the message with nobody asking, the version its writer last saved
     * being kept in it for {@link #revert}.
     */
    void autosave(MessageCompose.Prefill message) throws IOException, JSONException {
        byte[] original = message.autosavedAt > 0 ? message.original : source(held(message));
        store(message);
        message.original = original;
        message.autosavedAt = System.currentTimeMillis();
        message.stored = true;
    }

    /**
     * Puts back the version its writer last saved in place of the autosaved
     * one, or removes that one when there is none.
     *
     * <p>Byte for byte but for its {@code Message-ID}: a server may refuse one
     * it had. An autosaved version gone since was saved, sent or deleted in
     * another client, so nothing is put back.
     */
    void revert(MessageCompose.Prefill message) throws JSONException {
        String restored = "";
        if (held(message) != null) {
            if (message.original.length > 0) {
                String messageId = MailSubmit.messageId(message.from);
                byte[] source = renamed(message.original, messageId);
                restored = PimdirSummary.bare(messageId);
                add(message.draftCollection, restored, source);
            }
            remove(message);
        }
        message.draftId = restored;
        if (restored.isEmpty()) {
            message.draftCollection = "";
        }
        message.savedByHand();
    }

    /** Stages the message as a new one, then the removal of the version before. */
    private void store(MessageCompose.Prefill message) throws JSONException {
        String drafts = parts.mail().draftsOf(message.from);
        if (drafts == null) {
            throw new IllegalStateException(
                    context.getString(R.string.compose_draft_no_mailbox, message.from));
        }
        String date = MailSubmit.now();
        String messageId = MailSubmit.messageId(message.from);
        byte[] source =
                parts.clients()
                        .mail()
                        .compose(
                                new ComposeDraft(
                                        message.from,
                                        SenderName.of(context, message.from),
                                        message.to,
                                        message.cc,
                                        message.bcc,
                                        message.subject,
                                        message.body,
                                        message.rich,
                                        date,
                                        messageId,
                                        message.inReplyTo,
                                        message.references,
                                        true));
        String id = PimdirSummary.bare(messageId);
        add(drafts, id, source);
        remove(message);
        message.draftCollection = drafts;
        message.draftId = id;
    }

    private void add(String drafts, String id, byte[] source) throws JSONException {
        Derived derived = PimdirSql.derive(PimdirSummary.MAIL, source);
        stager().mutateAdd(
                        drafts,
                        id,
                        source,
                        Flags.of(Flags.Marker.SEEN, Flags.Marker.DRAFT),
                        derived.summary(),
                        derived.sortKey());
    }

    /** A draft's message as stored, empty for none. */
    private byte[] source(MailStore.StoredMessage draft) throws IOException {
        if (draft == null) {
            return new byte[0];
        }
        File source = parts.mail().sourceFile(draft);
        if (source == null) {
            throw new IOException("draft not on the phone: " + draft.id);
        }
        return Files.readAllBytes(source.toPath());
    }

    /**
     * {@code source} under another {@code Message-ID}, every other byte kept:
     * it is read a character a byte, so 8-bit parts come back as they were.
     */
    static byte[] renamed(byte[] source, String messageId) {
        String text = new String(source, StandardCharsets.ISO_8859_1);
        StringBuilder renamed = new StringBuilder("Message-ID: " + messageId + "\r\n");
        boolean dropping = false;
        int at = 0;
        while (at < text.length()) {
            int end = text.indexOf('\n', at);
            String line = text.substring(at, end < 0 ? text.length() : end + 1);
            if (line.trim().isEmpty()) {
                break;
            }
            boolean folded = line.startsWith(" ") || line.startsWith("\t");
            dropping =
                    folded ? dropping : line.toLowerCase(Locale.ROOT).startsWith("message-id:");
            if (!dropping) {
                renamed.append(line);
            }
            at += line.length();
        }
        return renamed.append(text, at, text.length())
                .toString()
                .getBytes(StandardCharsets.ISO_8859_1);
    }

    /**
     * Removes the version the message was opened from, if it is still there:
     * another client may have saved or sent it since. Failing, it is left
     * beside what replaces it.
     */
    void remove(MessageCompose.Prefill message) {
        MailStore.StoredMessage draft = held(message);
        if (draft == null) {
            return;
        }
        try {
            MailStager stager = stager();
            stager.mutateRemove(
                    draft.collection, stager.offline.handleFor(draft.collection, draft.id));
        } catch (Exception error) {
            Log.w("pimalaya", "draft not removed: " + draft.id, error);
        }
    }

    /** The version the message was opened from, null when there is none left. */
    MailStore.StoredMessage held(MessageCompose.Prefill message) {
        return message.draftId.isEmpty()
                ? null
                : parts.mail().message(message.draftCollection, message.draftId);
    }

    /**
     * Reads a draft back as the message to go on writing, out of its body
     * {@code source}; null for one the composer would lose part of.
     */
    MessageCompose.Prefill read(MailStore.StoredMessage draft, File source) throws IOException {
        ReopenedDraft read = parts.clients().mail().reopen(Files.readAllBytes(source.toPath()));
        boolean another =
                read != null
                        && !read.from().isEmpty()
                        && !read.from().equalsIgnoreCase(draft.accountEmail);
        if (read == null || another) {
            return null;
        }
        MessageCompose.Prefill message = new MessageCompose.Prefill();
        message.from = draft.accountEmail;
        message.to = read.to();
        message.cc = read.cc();
        message.bcc = read.bcc();
        message.subject = read.subject();
        message.body = read.body();
        message.rich = read.rich();
        message.inReplyTo = read.inReplyTo();
        message.references = read.references();
        message.parent = answered(draft.accountEmail, read.inReplyTo());
        message.draftCollection = draft.collection;
        message.draftId = draft.id;
        message.savedAt = draft.stamp;
        return message;
    }

    /** The message a reply answers, null when the account holds it no more. */
    private MailStore.StoredMessage answered(String email, String inReplyTo) {
        if (inReplyTo.isEmpty()) {
            return null;
        }
        String id = PimdirSummary.bare(inReplyTo.split(" ")[0]);
        for (PimdirCollections.Stored mailbox : parts.mail().loadMailboxes(List.of(email))) {
            MailStore.StoredMessage message = parts.mail().message(mailbox.id, id);
            if (message != null) {
                return message;
            }
        }
        return null;
    }

    private MailStager stager() {
        return new MailStager(parts.pimdir(), parts.clients());
    }
}
