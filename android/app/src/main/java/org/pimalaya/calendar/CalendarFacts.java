package org.pimalaya.calendar;

import android.content.Context;
import android.content.SharedPreferences;
import java.util.Map;
import org.json.JSONException;
import org.json.JSONObject;
import org.pimalaya.client.CalendarRights;
import org.pimalaya.pimdir.PimdirAccount;

/**
 * What the last listing said of each calendar beyond its roster row: what the
 * user may do with it, and how many people it is shared with.
 *
 * <p>So an account's settings say it offline. Keyed by collection id, app
 * state pimdir has no column for.
 */
public final class CalendarFacts {
    private static final String PREFS = "calendar-facts";

    private static final String RIGHTS = "rights:";

    private static final String PEOPLE = "people:";

    private CalendarFacts() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** What the user may do with a calendar, null where none is managed. */
    public static CalendarRights rights(Context context, String collection) {
        String kept = prefs(context).getString(RIGHTS + collection, null);
        try {
            return kept == null ? null : CalendarRights.from(new JSONObject(kept));
        } catch (JSONException error) {
            return null;
        }
    }

    /** How many people a calendar is shared with, -1 until they are listed. */
    public static int people(Context context, String collection) {
        return prefs(context).getInt(PEOPLE + collection, -1);
    }

    /** Keeps how many people a calendar is shared with. */
    public static void people(Context context, String collection, int count) {
        prefs(context).edit().putInt(PEOPLE + collection, count).apply();
    }

    /**
     * Keeps what a listing of {@code account} (an account id) said of each of
     * its calendars, by collection id, and drops those it no longer lists.
     */
    static void keep(Context context, String account, Map<String, CalendarRights> listed) {
        SharedPreferences.Editor editor = prefs(context).edit();
        for (String key : prefs(context).getAll().keySet()) {
            String collection = key.substring(key.indexOf(':') + 1);
            if (PimdirAccount.accountIdOf(collection).equals(account)
                    && !listed.containsKey(collection)) {
                editor.remove(key);
            }
        }
        for (Map.Entry<String, CalendarRights> calendar : listed.entrySet()) {
            editor.putString(RIGHTS + calendar.getKey(), calendar.getValue().toJson().toString());
        }
        editor.apply();
    }
}
