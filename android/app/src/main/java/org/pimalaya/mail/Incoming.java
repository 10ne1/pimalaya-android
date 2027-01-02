package org.pimalaya.mail;

import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;

import org.pimalaya.ui.Recipient;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * What another app handed over: files or a {@code mailto:} link for a message,
 * or a text for a task.
 *
 * <p>Nothing in it is trusted to be right: it only fills fields its reader
 * sees, and a file is taken on the word of {@link #of}'s caller.
 *
 * @param task the text of a task, null for a message
 * @param to the recipients, as the composer's field spells them
 * @param cc the carbon copies
 * @param bcc the blind carbon copies
 * @param subject the subject, on one line
 * @param text the text, as it reads
 * @param files the files to attach
 * @param refused how many files were not taken
 */
public record Incoming(
        String task,
        String to,
        String cc,
        String bcc,
        String subject,
        String text,
        List<Uri> files,
        int refused) {
    /**
     * The fields of a link that are taken (RFC 6068). Any other is not, a file
     * to attach above all: a page could name one of the phone's.
     */
    private static final Set<String> FIELDS = Set.of("to", "cc", "bcc", "subject", "body");

    /**
     * What an intent hands over, null for nothing; {@code takes} tells which
     * files may be.
     */
    public static Incoming of(Intent intent, Predicate<Uri> takes) {
        String action = intent.getAction();
        if (Intent.ACTION_SENDTO.equals(action) || Intent.ACTION_VIEW.equals(action)) {
            return link(intent);
        }
        if (!Intent.ACTION_SEND.equals(action) && !Intent.ACTION_SEND_MULTIPLE.equals(action)) {
            return null;
        }
        List<Uri> shared = streams(intent);
        // NOTE: told apart by the files it names, not by those taken.
        if (shared.isEmpty() && "text/plain".equals(intent.getType())) {
            String subject = line(text(intent, Intent.EXTRA_SUBJECT));
            String text = text(intent, Intent.EXTRA_TEXT);
            String both = subject.isEmpty() || text.isEmpty() ? subject + text : subject + "\n" + text;
            return new Incoming(both.trim(), "", "", "", "", "", List.of(), 0);
        }
        List<Uri> files = new ArrayList<>(shared);
        files.removeIf(takes.negate());
        return message(intent, Map.of(), files, shared.size() - files.size());
    }

    private static Incoming link(Intent intent) {
        String link = String.valueOf(intent.getData());
        String scheme = "mailto:";
        if (!link.regionMatches(true, 0, scheme, 0, scheme.length())) {
            return null;
        }
        String[] halves = link.substring(scheme.length()).split("\\?", 2);
        Map<String, String> fields = new HashMap<>();
        fields.put("to", addresses(halves[0]));
        for (String field : halves.length < 2 ? new String[0] : halves[1].split("&")) {
            String[] pair = field.split("=", 2);
            String name = Uri.decode(pair[0]).toLowerCase(Locale.ROOT);
            if (pair.length < 2 || !FIELDS.contains(name)) {
                continue;
            }
            boolean people = !name.equals("subject") && !name.equals("body");
            fields.merge(
                    name,
                    people ? addresses(pair[1]) : Uri.decode(pair[1]),
                    (first, more) -> people ? joined(first, more) : first);
        }
        return message(intent, fields, List.of(), 0);
    }

    /** A message of the link's {@code fields}, the intent's own where empty. */
    private static Incoming message(
            Intent intent, Map<String, String> fields, List<Uri> files, int refused) {
        return new Incoming(
                null,
                people(fields.get("to"), intent, Intent.EXTRA_EMAIL),
                people(fields.get("cc"), intent, Intent.EXTRA_CC),
                people(fields.get("bcc"), intent, Intent.EXTRA_BCC),
                line(filled(fields.get("subject"), intent, Intent.EXTRA_SUBJECT)),
                filled(fields.get("body"), intent, Intent.EXTRA_TEXT).replaceAll("\r\n?", "\n"),
                List.copyOf(files),
                refused);
    }

    private static String filled(String field, Intent intent, String extra) {
        return field == null || field.isEmpty() ? text(intent, extra) : field;
    }

    private static String people(String field, Intent intent, String extra) {
        if (field != null && !field.isEmpty()) {
            return field;
        }
        String[] named = intent.getStringArrayExtra(extra);
        String people = "";
        for (String one : named == null ? new String[0] : named) {
            people = joined(people, one == null ? "" : line(one));
        }
        return Recipient.join(Recipient.parse(people));
    }

    /**
     * A link's recipients, parted before they are decoded: an escaped comma is
     * the address's own. Each is then read as if it was typed.
     */
    private static String addresses(String encoded) {
        List<Recipient> people = new ArrayList<>();
        for (String one : encoded.split(",")) {
            people.addAll(Recipient.parse(line(Uri.decode(one))));
        }
        return Recipient.join(people);
    }

    private static String joined(String first, String more) {
        return first.isEmpty() || more.isEmpty() ? first + more : first + ", " + more;
    }

    /** A text on one line, as a header holds it. */
    private static String line(String text) {
        return text.replaceAll("\\p{Cntrl}+", " ").trim();
    }

    private static String text(Intent intent, String extra) {
        CharSequence text = intent.getCharSequenceExtra(extra);
        return text == null ? "" : text.toString();
    }

    /** The files an intent names, each read anew from what it says it is. */
    @SuppressWarnings("deprecation")
    private static List<Uri> streams(Intent intent) {
        Bundle extras = intent.getExtras();
        Object named = extras == null ? null : extras.get(Intent.EXTRA_STREAM);
        List<Uri> streams = new ArrayList<>();
        for (Object one : named instanceof List<?> several ? several : one(named)) {
            if (one instanceof Uri uri) {
                // NOTE: a crafted one could answer another authority than the
                // one its own text has.
                streams.add(Uri.parse(uri.toString()));
            }
        }
        return streams;
    }

    private static List<?> one(Object named) {
        return named == null ? List.of() : List.of(named);
    }

    /** The message to open, its files still to be copied in. */
    MessageCompose.Prefill message() {
        MessageCompose.Prefill message = new MessageCompose.Prefill();
        message.to = to;
        message.cc = cc;
        message.bcc = bcc;
        message.subject = subject;
        message.body = text;
        message.literal = true;
        message.shared = files;
        return message;
    }
}
