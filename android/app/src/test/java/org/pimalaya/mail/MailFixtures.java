package org.pimalaya.mail;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.pimalaya.client.Clients;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;

import java.util.ArrayList;
import java.util.List;

/** The mail store read back whole, for the tests. */
public final class MailFixtures {
    private MailFixtures() {}

    /**
     * A message to queue from {@code from}, its {@code Message-ID}, subject and
     * date (RFC 5322, none when null) what the outbox lists it by.
     */
    static byte[] outgoing(String from, String messageId, String subject, String date) {
        StringBuilder message = new StringBuilder();
        if (date != null) {
            message.append("Date: ").append(date).append("\r\n");
        }
        message.append("Message-ID: <").append(messageId).append(">\r\n")
                .append("From: ").append(from).append("\r\n")
                .append("To: bob@example.org\r\n")
                .append("Subject: ").append(subject).append("\r\n\r\n")
                .append("the body\r\n");
        return message.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);
    }

    /** Saves a draft of {@code from}, as the composer does. */
    public static void draft(Context context, PimdirDb pimdir, String from, String subject)
            throws Exception {
        draft(context, pimdir, from, "", "", subject);
    }

    /** Saves a draft written to {@code to} and {@code cc}, each empty for nobody. */
    public static void draft(
            Context context, PimdirDb pimdir, String from, String to, String cc, String subject)
            throws Exception {
        MessageCompose.Prefill message = new MessageCompose.Prefill();
        message.from = from;
        message.to = to;
        message.cc = cc;
        message.subject = subject;
        message.rich = false;
        MailStore store = new MailStore(context, pimdir);
        new MailDrafts(context, new MailParts(pimdir, Clients.real(), store, null, null, null))
                .save(message);
    }

    /** Files {@code source} among the drafts of {@code from}, as another client wrote it. */
    public static void file(Context context, PimdirDb pimdir, String from, String source)
            throws Exception {
        byte[] bytes = source.getBytes(java.nio.charset.StandardCharsets.UTF_8);
        org.pimalaya.client.Derived derived =
                org.pimalaya.client.PimdirSql.derive(PimdirSummary.MAIL, bytes);
        new MailStager(pimdir, Clients.real())
                .mutateAdd(
                        new MailStore(context, pimdir).draftsOf(from),
                        derived.linkId(),
                        bytes,
                        org.pimalaya.client.Flags.of(
                                org.pimalaya.client.Flags.Marker.SEEN,
                                org.pimalaya.client.Flags.Marker.DRAFT),
                        derived.summary(),
                        derived.sortKey());
    }

    /** A stored message's source. */
    public static String source(MailStore store, MailStore.StoredMessage message) {
        try {
            return new String(
                    java.nio.file.Files.readAllBytes(store.sourceFile(message).toPath()),
                    java.nio.charset.StandardCharsets.UTF_8);
        } catch (java.io.IOException error) {
            throw new AssertionError(error);
        }
    }

    /** Takes a message off the phone, as a sync told by the server does. */
    public static void remove(PimdirDb pimdir, MailStore.StoredMessage message)
            throws JSONException {
        MailStager stager = new MailStager(pimdir, Clients.real());
        stager.mutateRemove(
                message.collection, stager.offline.handleFor(message.collection, message.id));
    }

    /** Files one message in {@code collection} as the sync would, read or not. */
    public static void received(
            PimdirDb pimdir, String collection, String handle, boolean seen)
            throws JSONException {
        String date = "2026-10-07T08:00:00Z";
        JSONArray flags = new JSONArray();
        if (seen) {
            flags.put("\\Seen");
        }
        JSONObject placement =
                new JSONObject()
                        .put("collection", collection)
                        .put("handle", handle)
                        .put("linkId", handle)
                        .put("level", "meta")
                        .put("status", "clean")
                        .put(
                                "summary",
                                PimdirSummary.mail(
                                        handle + "@example.org", handle, "", "bob@example.org",
                                        null, date, 0, false))
                        .put("sortKey", PimdirSummary.mailSortKey(date))
                        .put("flags", flags)
                        .put("base", new JSONObject().put("flags", flags));
        JSONArray writes =
                new JSONArray().put(new JSONObject().put("op", "upsert").put("placement", placement));
        String reply =
                new MailStager(pimdir, Clients.real())
                        .serve(new JSONObject().put("op", "write").put("writes", writes).toString());
        if (!"{}".equals(reply)) {
            throw new IllegalStateException(reply);
        }
    }

    /** Queues {@link #outgoing} from {@code from} in its outbox. */
    public static void queue(
            MailStore store, String from, String messageId, String subject, String date) {
        store.outbox().queueSubmission(from, outgoing(from, messageId, subject, date));
    }

    /**
     * Every account's messages: the waiting ones on top, the rest newest first.
     *
     * <p>Waiting messages come from the queue (STORAGE section 15.4), the rest
     * by sort key, at most {@code limit} of them.
     */
    public static List<MailStore.StoredMessage> merged(MailStore store, int limit) {
        List<MailStore.StoredMessage> messages = new ArrayList<>(store.outbox().outgoing());
        messages.addAll(
                store.page(
                        store.query((account, mailbox) -> true, false, false, ""),
                        null,
                        0,
                        limit));
        return messages;
    }
}
