package org.pimalaya.mail;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.Collection;
import org.pimalaya.pimdir.PimdirCollections;

/**
 * Which mailboxes carry a count in the drawer, as each account's settings say.
 *
 * <p>The inbox and the drafts until chosen otherwise, so a mailbox the server
 * adds later carries none.
 */
public final class MailCounts {
    private static final String PREFS = "mail-counts";

    private MailCounts() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** Whether the mailbox's row carries its count. */
    public static boolean shown(Context context, PimdirCollections.Stored mailbox) {
        boolean usual = "inbox".equals(mailbox.role) || "drafts".equals(mailbox.role);
        return prefs(context).getBoolean(mailbox.id, usual);
    }

    /** Sets whether it does. */
    public static void show(Context context, String collection, boolean shown) {
        prefs(context).edit().putBoolean(collection, shown).apply();
    }

    /** Drops what was chosen for mailboxes that are gone. */
    public static void forget(Context context, Collection<String> collections) {
        SharedPreferences.Editor editor = prefs(context).edit();
        for (String collection : collections) {
            editor.remove(collection);
        }
        editor.apply();
    }
}
