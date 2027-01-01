package org.pimalaya.client;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * One stored draft as the composer's fields.
 *
 * <p>Mirrors rs/mail/draft.rs {@code Reopened}.
 *
 * @param from the sender's address, empty when the draft names none
 * @param to the recipients with their names, as {@link ComposeDraft} spells
 *     them
 * @param cc the carbon copies
 * @param bcc the blind carbon copies
 * @param subject the decoded subject
 * @param body the text, Markdown when {@code rich} is true
 * @param rich whether the text is Markdown; null when it reads the same as
 *     Markdown and as plain text
 * @param inReplyTo the {@code Message-ID} replied to, in brackets, or empty
 * @param references the thread a reply continues, space separated, or empty
 * @param attachments the files it goes with, in order
 */
public record ReopenedDraft(
        String from,
        String to,
        String cc,
        String bcc,
        String subject,
        String body,
        Boolean rich,
        String inReplyTo,
        String references,
        List<Attached> attachments) {
    /**
     * One file of a draft, mirroring rs/mail/draft.rs {@code Attached}.
     *
     * @param name the file name, empty when the part names none
     * @param mime the media type, lowercased; empty when unstated
     * @param size the decoded size in octets
     * @param path the file its complete part was written to
     */
    public record Attached(String name, String mime, long size, String path) {
        static List<Attached> list(JSONArray files) {
            List<Attached> attached = new ArrayList<>();
            for (int index = 0; files != null && index < files.length(); index++) {
                JSONObject file = files.optJSONObject(index);
                attached.add(
                        new Attached(
                                file.optString("name"),
                                file.optString("mime"),
                                file.optLong("size"),
                                file.optString("path")));
            }
            return List.copyOf(attached);
        }
    }

    /** A {@code reopenDraft} reply, null for a draft the composer cannot hold. */
    static ReopenedDraft from(JSONObject reply) {
        if (!reply.has("format")) {
            return null;
        }
        String format = reply.optString("format");
        return new ReopenedDraft(
                reply.optString("from"),
                reply.optString("to"),
                reply.optString("cc"),
                reply.optString("bcc"),
                reply.optString("subject"),
                reply.optString("body"),
                "either".equals(format) ? null : Boolean.valueOf("markdown".equals(format)),
                reply.optString("inReplyTo"),
                reply.optString("references"),
                Attached.list(reply.optJSONArray("attachments")));
    }
}
