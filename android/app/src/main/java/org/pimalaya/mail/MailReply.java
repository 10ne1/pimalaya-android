package org.pimalaya.mail;

import org.pimalaya.ui.Recipient;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** A reply's and a forward's text decisions, apart from {@link MessageView}. */
final class MailReply {
    private MailReply() {}

    /** Who a reply goes to and who it copies, as the composer's fields. */
    record People(String to, String cc) {}

    /**
     * A reply to everyone on the message, the account's own address left out,
     * each once, under the name the message gives them.
     *
     * <p>A message the account sent answers its recipients instead. The two
     * headers are null before the body loads; the reply then goes to the sender
     * alone.
     */
    static People replyAll(
            String accountEmail,
            String fromName,
            String fromAddress,
            String toHeader,
            String ccHeader) {
        Map<String, Recipient> to = new LinkedHashMap<>();
        Map<String, Recipient> cc = new LinkedHashMap<>();
        if (!fromAddress.isEmpty()) {
            to.put(key(fromAddress), new Recipient(fromName, fromAddress));
        }
        if (toHeader != null) {
            add(to, toHeader);
            add(cc, ccHeader);
            cc.keySet().removeAll(to.keySet());
        }
        to.remove(key(accountEmail));
        cc.remove(key(accountEmail));
        return new People(Recipient.join(to.values()), Recipient.join(cc.values()));
    }

    /** Adds those a header names with an address, the first name kept. */
    private static void add(Map<String, Recipient> people, String header) {
        for (Recipient recipient : Recipient.parse(header)) {
            if (recipient.address().contains("@")) {
                people.putIfAbsent(key(recipient.address()), recipient);
            }
        }
    }

    /** What tells one address from another, in any case. */
    private static String key(String address) {
        return address.toLowerCase(Locale.ROOT);
    }

    /** A subject carrying a prefix once, however many rounds it went. */
    static String prefixed(String prefix, String subject) {
        return subject.regionMatches(true, 0, prefix, 0, prefix.length())
                ? subject
                : prefix + " " + subject;
    }

    /** Every line marked as quoted, the way RFC 3676 section 4.5 reads it. */
    static String quoted(String text) {
        StringBuilder quote = new StringBuilder();
        for (String line : text.split("\n", -1)) {
            quote.append(line.startsWith(">") ? ">" : "> ").append(line).append('\n');
        }
        return quote.toString();
    }

    /** The `In-Reply-To` of a reply in a thread: its last `Message-ID`. */
    static String inReplyTo(List<String> thread) {
        return thread.get(thread.size() - 1);
    }

    /** A threaded reply's `References`: every `Message-ID`, space separated. */
    static String references(List<String> thread) {
        return String.join(" ", thread);
    }
}
