package org.pimalaya.ui;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Whom a message is written to, as an address field spells it: an address
 * alone or {@code Name <address>}, a name holding any of the list's own
 * characters in quotes.
 *
 * <p>Mirrors rust/src/mail/recipient.rs, which reads a field and writes one.
 *
 * @param name the display name on one line, empty when there is none
 * @param address the address, or what was typed so far of one
 */
public record Recipient(String name, String address) {
    private static final String QUOTED = "\"(?:[^\"\\\\]++|\\\\.)*+\"";

    /**
     * An entry with its address in angle brackets, else a word; an address
     * before a name, in a list with no commas, is no part of the name.
     */
    private static final Pattern ENTRY =
            Pattern.compile(
                    "((?:" + QUOTED + "|[^\"<>,;@]++)*+)<((?:" + QUOTED + "|[^\"<>,;]++)*+)>"
                            + "|((?:" + QUOTED + "|[^\\s,;\"]++|\")++)",
                    Pattern.DOTALL);

    /**
     * On one line, a name only repeating the address dropped, one with no
     * address taken for what was typed of it, in its quotes if it needs them.
     */
    public Recipient {
        name = name.replaceAll("[\\s\\p{Cntrl}]+", " ").trim();
        address = address.trim();
        if (name.equalsIgnoreCase(address)) {
            name = "";
        } else if (address.isEmpty()) {
            address = spelled(name);
            name = "";
        }
    }

    /**
     * The recipients of a field or of a pasted list, set apart by commas,
     * semicolons or, where no name stands before an address, spaces. An
     * address before itself in brackets is one recipient.
     */
    public static List<Recipient> parse(String field) {
        List<Recipient> recipients = new ArrayList<>();
        Matcher entry = ENTRY.matcher(field);
        int after = -1;
        while (entry.find()) {
            Recipient recipient =
                    entry.group(3) != null
                            ? new Recipient("", entry.group(3))
                            : new Recipient(unquoted(entry.group(1)), entry.group(2));
            boolean repeated =
                    entry.start() == after
                            && entry.group(3) == null
                            && recipient.name.isEmpty()
                            && recipient.address.equalsIgnoreCase(
                                    recipients.get(recipients.size() - 1).address);
            if (!recipient.address.isEmpty() && !repeated) {
                recipients.add(recipient);
            }
            after = entry.group(3) != null && !recipient.address.isEmpty() ? entry.end() : -1;
        }
        return recipients;
    }

    /** The recipients as one field. */
    public static String join(Iterable<Recipient> recipients) {
        List<String> all = new ArrayList<>();
        for (Recipient recipient : recipients) {
            all.add(recipient.toString());
        }
        return String.join(", ", all);
    }

    /** As a reader sees it, its name with no quotes of the field's. */
    public String shown() {
        return name.isEmpty() ? address : name + " <" + address + ">";
    }

    /** As a field spells it, read back whole by {@link #parse}. */
    @Override
    public String toString() {
        if (name.isEmpty()) {
            return address.chars().anyMatch(Recipient::blank)
                    ? "<" + address + ">"
                    : address;
        }
        return spelled(name) + " <" + address + ">";
    }

    /** A name as it is, or in quotes with any of the list's own characters. */
    private static String spelled(String name) {
        boolean bare = name.chars().noneMatch(character -> "\"\\,;<>@".indexOf(character) >= 0);
        return bare ? name : "\"" + name.replace("\\", "\\\\").replace("\"", "\\\"") + "\"";
    }

    /** Whether a character may part two words, on Android's own reading too. */
    private static boolean blank(int character) {
        return Character.isWhitespace(character) || Character.isSpaceChar(character);
    }

    /** A name with its quotes gone and its escapes undone. */
    private static String unquoted(String name) {
        StringBuilder text = new StringBuilder();
        for (int index = 0; index < name.length(); index++) {
            char character = name.charAt(index);
            if (character == '\\' && index + 1 < name.length()) {
                text.append(name.charAt(++index));
            } else if (character != '"' && character != '\\') {
                text.append(character);
            }
        }
        return text.toString();
    }
}
