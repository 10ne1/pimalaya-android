package org.pimalaya.mail;

import android.content.Context;
import android.util.Log;

import org.json.JSONException;
import org.pimalaya.R;
import org.pimalaya.client.ComposeDraft;
import org.pimalaya.client.Description;
import org.pimalaya.client.Flags;
import org.pimalaya.client.ReopenedDraft;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirSummary;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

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
     * Saves the message among its account's drafts, in place of the version it
     * was opened from, and makes it the version to save over next; nothing to
     * do when that one holds this very text, gone since or not: another client
     * then sent or deleted it.
     */
    void save(MessageCompose.Prefill message) throws IOException, JSONException {
        if (message.stored) {
            return;
        }
        String drafts = parts.mail().draftsOf(message.from);
        if (drafts == null) {
            throw new IllegalStateException(
                    context.getString(R.string.compose_draft_no_mailbox, message.from));
        }
        String date = MailSubmit.now();
        String messageId = MailSubmit.messageId(message.from);
        ComposeDraft draft =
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
                        true,
                        message.paths());
        String id = PimdirSummary.bare(messageId);
        File scratch = MailEngine.scratch(context);
        try {
            File source = new File(scratch, "draft");
            Description described = parts.clients().mail().compose(draft, source);
            stager().mutateAdd(
                            drafts,
                            id,
                            source,
                            described,
                            Flags.of(Flags.Marker.SEEN, Flags.Marker.DRAFT),
                            described.summary(),
                            PimdirSummary.mailSortKey(date));
        } finally {
            MailEngine.discard(scratch);
        }
        remove(message);
        message.draftCollection = drafts;
        message.draftId = id;
        message.savedAt = System.currentTimeMillis();
        message.stored = true;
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
     * {@code source}, its files in a directory of their own; null for one the
     * composer would lose part of.
     */
    MessageCompose.Prefill read(MailStore.StoredMessage draft, File source) throws IOException {
        File dir = new ComposeFiles(context).fresh();
        Files.createDirectories(dir.toPath());
        MessageCompose.Prefill message = null;
        try {
            message = read(draft, parts.clients().mail().reopen(source, dir));
        } finally {
            if (message == null || message.attachments.isEmpty()) {
                ComposeFiles.drop(dir);
            } else {
                message.dir = dir;
            }
        }
        return message;
    }

    private MessageCompose.Prefill read(MailStore.StoredMessage draft, ReopenedDraft read) {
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
        List<ComposeFiles.Part> attachments = new ArrayList<>();
        for (ReopenedDraft.Attached file : read.attachments()) {
            attachments.add(
                    new ComposeFiles.Part(
                            new File(file.path()), file.name(), file.mime(), file.size()));
        }
        message.attachments = List.copyOf(attachments);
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
