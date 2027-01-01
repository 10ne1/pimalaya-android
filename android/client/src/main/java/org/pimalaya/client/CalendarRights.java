package org.pimalaya.client;

import org.json.JSONException;
import org.json.JSONObject;

/**
 * What the user may do with a calendar itself, as its server states it
 * (rs/calendar/manage.rs {@code CalendarRights}).
 *
 * @param access the user's access, as the server spells it; empty where it
 *     has no one word for it
 * @param primary whether it is the account's primary or default calendar,
 *     never deleted
 * @param owned whether it is the user's own, its name everyone's; what the
 *     server does not say is never theirs to delete
 * @param owner who shares it with the user, by address, or null
 * @param rename whether its name changes, for everyone or the user alone
 * @param recolor whether its color changes
 * @param delete whether it is deleted with its events, for everyone
 * @param unlist whether it leaves the user's list, itself untouched
 * @param share whether the user changes the people it is shared with
 */
public record CalendarRights(
        String access,
        boolean primary,
        boolean owned,
        String owner,
        boolean rename,
        boolean recolor,
        boolean delete,
        boolean unlist,
        boolean share) {
    /** The rights as the bridge, or {@link #toJson}, wrote them. */
    public static CalendarRights from(JSONObject rights) {
        return new CalendarRights(
                rights.optString("access"),
                rights.optBoolean("primary"),
                rights.optBoolean("owned"),
                Json.optString(rights, "owner"),
                rights.optBoolean("rename"),
                rights.optBoolean("recolor"),
                rights.optBoolean("delete"),
                rights.optBoolean("unlist"),
                rights.optBoolean("share"));
    }

    /** The rights as the bridge writes them, for the app to keep. */
    public JSONObject toJson() {
        try {
            return new JSONObject()
                    .put("access", access)
                    .put("primary", primary)
                    .put("owned", owned)
                    .putOpt("owner", owner)
                    .put("rename", rename)
                    .put("recolor", recolor)
                    .put("delete", delete)
                    .put("unlist", unlist)
                    .put("share", share);
        } catch (JSONException error) {
            throw new PimalayaException("Unwritable calendar rights: " + error.getMessage());
        }
    }
}
