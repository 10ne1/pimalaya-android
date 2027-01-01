package org.pimalaya.mail;

import org.json.JSONException;
import org.pimalaya.client.ComposeDraft;
import org.pimalaya.client.Description;
import org.pimalaya.client.Flags;
import org.pimalaya.client.MailClient;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.ui.Recipient;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.TimeZone;
import java.util.UUID;

/**
 * Puts one composed message in its account's outbox.
 *
 * <p>Nothing is handed over here: the next sync carries it out, so a message is
 * sent with the radio off and the composer waits for a disk write only.
 */
public final class MailSubmit {
    /** The pattern an RFC 5322 date is written in (section 3.3). */
    private static final String DATE_FORMAT = "EEE, d MMM yyyy HH:mm:ss Z";

    private final MailClient client;
    private final MailStore mail;

    /** The sender's driver, staging the sent copy. */
    private final MailStager engine;

    /** Queues into {@code mail}, staging sent copies on {@code engine}. */
    public MailSubmit(MailClient client, MailStore mail, MailStager engine) {
        this.client = client;
        this.mail = mail;
        this.engine = engine;
    }

    /**
     * What the composer's fields say, read on the main thread.
     *
     * <p>Address fields as {@link Recipient} spells them; the reply's headers empty outside one;
     * the body Markdown when the message is rich; the files it goes with, each the path of its
     * part.
     */
    public record Draft(
            String from,
            String fromName,
            String to,
            String cc,
            String bcc,
            String subject,
            String body,
            boolean markdown,
            String inReplyTo,
            String references,
            List<String> attachments) {}

    /**
     * Queues a draft stamped now under a fresh {@link #messageId}, so
     * composition stays a pure function.
     */
    void queue(Draft draft, String messageId) throws IOException, JSONException {
        queue(
                new ComposeDraft(
                        draft.from(),
                        draft.fromName(),
                        draft.to(),
                        draft.cc(),
                        draft.bcc(),
                        draft.subject(),
                        draft.body(),
                        draft.markdown(),
                        now(),
                        messageId,
                        draft.inReplyTo(),
                        draft.references(),
                        false,
                        draft.attachments()));
    }

    /**
     * Composes the draft, queues its submission and stages its sent copy.
     *
     * <p>The `Message-ID` is the identity the payload names it by, stamped on
     * the message, so the sent copy the sync files comes back under it.
     */
    public void queue(ComposeDraft draft) throws IOException, JSONException {
        File dir = MailEngine.scratch(engine.context());
        try {
            File source = new File(dir, "message");
            Description described = client.compose(draft, source);
            mail.outbox().queueSubmission(draft.from(), Files.readAllBytes(source.toPath()));
            stageSentCopy(draft, source, described);
        } finally {
            MailEngine.discard(dir);
        }
    }

    /**
     * Stages the sender's copy in the sent mailbox, shown at once.
     *
     * <p>Gmail, Graph and JMAP file sent mail: their listing lands it by
     * `Message-ID`; elsewhere it is appended once sent (pimdir SYNC §5). None
     * for an account marking no sent mailbox.
     */
    private void stageSentCopy(ComposeDraft draft, File source, Description described)
            throws IOException, JSONException {
        String sent = mail.sentOf(draft.from());
        if (sent == null) {
            return;
        }
        List<Recipient> recipients =
                Recipient.parse(Objects.requireNonNullElse(draft.to(), ""));
        engine.mutateAdd(
                sent,
                PimdirSummary.bare(draft.messageId()),
                source,
                described,
                Flags.of(Flags.Marker.SEEN),
                PimdirSummary.mail(
                        draft.messageId(),
                        Objects.requireNonNullElse(draft.subject(), ""),
                        null,
                        draft.from(),
                        recipients.isEmpty() ? "" : recipients.get(0).address(),
                        draft.date(),
                        described.size(),
                        !draft.attachments().isEmpty()),
                PimdirSummary.mailSortKey(draft.date()));
    }

    /** Now, as the date RFC 5322 section 3.3 writes. */
    public static String now() {
        SimpleDateFormat format = new SimpleDateFormat(DATE_FORMAT, Locale.US);
        format.setTimeZone(TimeZone.getDefault());
        return format.format(new Date());
    }

    /** A fresh `Message-ID` under the sender's domain (RFC 5322 3.6.4). */
    public static String messageId(String email) {
        int at = email.lastIndexOf('@');
        String domain = at < 0 ? "pimalaya.android" : email.substring(at + 1);
        return "<" + UUID.randomUUID() + "@" + domain + ">";
    }
}
