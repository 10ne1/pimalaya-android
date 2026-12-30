package org.pimalaya.mail;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;
import java.util.List;
import org.pimalaya.client.Mailbox;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirCollections;

/**
 * Which count each mailbox carries in the drawer, as its account's settings
 * say, and the totals its server last told.
 *
 * <p>Until chosen, the inbox its unread messages, the drafts all of theirs and
 * the others none, so a mailbox the server adds later carries none.
 */
public final class MailCounts {
    /** What a mailbox's row counts. */
    public enum Kind {
        NONE,
        UNREAD,
        ALL
    }

    private static final String PREFS = "mail-counts";

    /** The suffix of the key telling every message from the unread ones. */
    private static final String WHOLE = ":whole";

    /** The messages each mailbox holds on its server, by collection. */
    private static final String TOTALS = "mail-totals";

    private MailCounts() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static SharedPreferences totals(Context context) {
        return context.getSharedPreferences(TOTALS, Context.MODE_PRIVATE);
    }

    /** What the mailbox's row counts. */
    public static Kind of(Context context, PimdirCollections.Stored mailbox) {
        boolean drafts = "drafts".equals(mailbox.role);
        SharedPreferences chosen = prefs(context);
        if (!chosen.getBoolean(mailbox.id, drafts || "inbox".equals(mailbox.role))) {
            return Kind.NONE;
        }
        return chosen.getBoolean(mailbox.id + WHOLE, drafts) ? Kind.ALL : Kind.UNREAD;
    }

    /** Sets what it counts. */
    public static void choose(Context context, String collection, Kind kind) {
        SharedPreferences.Editor editor = prefs(context).edit();
        editor.putBoolean(collection, kind != Kind.NONE);
        if (kind != Kind.NONE) {
            editor.putBoolean(collection + WHOLE, kind == Kind.ALL);
        }
        editor.apply();
    }

    /**
     * Keeps the totals of an account's roster just read; one that states none
     * drops what was held.
     */
    static void told(Context context, String accountId, List<Mailbox> mailboxes) {
        SharedPreferences.Editor editor = totals(context).edit();
        for (Mailbox mailbox : mailboxes) {
            String collection = PimdirAccount.collectionId(accountId, mailbox.name());
            if (mailbox.total() == null) {
                editor.remove(collection);
            } else {
                editor.putLong(collection, mailbox.total());
            }
        }
        editor.apply();
    }

    /** How many messages its server last said a mailbox holds, 0 if it did not. */
    static long total(Context context, String collection) {
        return totals(context).getLong(collection, 0);
    }

    /** Whether the server told the total of any of these mailboxes. */
    public static boolean tells(Context context, Collection<String> collections) {
        SharedPreferences told = totals(context);
        for (String collection : collections) {
            if (told.contains(collection)) {
                return true;
            }
        }
        return false;
    }

    /** Drops what was kept for mailboxes that are gone. */
    public static void forget(Context context, Collection<String> collections) {
        SharedPreferences.Editor chosen = prefs(context).edit();
        SharedPreferences.Editor told = totals(context).edit();
        for (String collection : collections) {
            chosen.remove(collection).remove(collection + WHOLE);
            told.remove(collection);
        }
        chosen.apply();
        told.apply();
    }
}
