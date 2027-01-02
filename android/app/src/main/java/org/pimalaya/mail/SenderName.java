package org.pimalaya.mail;

import android.content.Context;
import android.content.SharedPreferences;
import org.pimalaya.ui.Recipient;

/**
 * The name each account's mail goes out under: the one its settings say, else
 * the one its server keeps.
 *
 * <p>The display part of the {@code From} header, empty to send the bare
 * address.
 */
public final class SenderName {
    private static final String PREFS = "sender-names";

    /** The servers' names, as their last passes read them. */
    private static final String LEARNED = "sender-names-server";

    private SenderName() {}

    /** The account's name, its server's when none is set, empty with neither. */
    public static String of(Context context, String email) {
        return read(context, PREFS, email).isEmpty()
                ? read(context, LEARNED, email)
                : read(context, PREFS, email);
    }

    /**
     * Sets the account's name, an empty one or the server's own leaving it to
     * the server.
     */
    public static void set(Context context, String email, String name) {
        write(context, PREFS, email, name.equals(read(context, LEARNED, email)) ? "" : name);
    }

    /** Keeps the name the account's server has, an empty one removing it. */
    public static void learn(Context context, String email, String name) {
        write(context, LEARNED, email, new Recipient(name, email).name());
    }

    /** Forgets both names of an account. */
    public static void forget(Context context, String email) {
        write(context, PREFS, email, "");
        write(context, LEARNED, email, "");
    }

    private static String read(Context context, String prefs, String email) {
        return context.getSharedPreferences(prefs, Context.MODE_PRIVATE).getString(email, "");
    }

    private static void write(Context context, String prefs, String email, String name) {
        SharedPreferences.Editor editor =
                context.getSharedPreferences(prefs, Context.MODE_PRIVATE).edit();
        if (name.isEmpty()) {
            editor.remove(email);
        } else {
            editor.putString(email, name);
        }
        editor.apply();
    }
}
