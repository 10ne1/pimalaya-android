package org.pimalaya.client;

import org.json.JSONObject;

/**
 * A calendar listed from the server (rs/calendar.rs {@code Calendar}).
 *
 * @param id the last non-empty path segment of the collection URL
 * @param name the display name, falling back to the id
 * @param url absolute collection URL, the target of every event operation
 * @param description free-form description, or null
 * @param color display colour, or null
 * @param role pimdir's role: {@link #DEFAULT} for the default calendar (JMAP
 *     {@code isDefault}, Graph's default, Google's primary), else empty
 * @param writable whether events may be written; true where the source is mute
 * @param vevent whether its server takes an event there, as {@code vtodo}:
 *     false for a task list
 * @param vtodo whether its server takes a to-do there: false when its CalDAV
 *     {@code supported-calendar-component-set} names components but not
 *     {@code VTODO}, true when it names {@code VTODO}, null when it states
 *     none or the backend has no such set
 * @param rights what the user may do with the calendar itself, null for a
 *     task list of Microsoft's or Google's
 */
public record Calendar(
        String id,
        String name,
        String url,
        String description,
        String color,
        String role,
        boolean writable,
        Boolean vevent,
        Boolean vtodo,
        CalendarRights rights) {
    /** The role a source gives the calendar it writes to when none is named. */
    public static final String DEFAULT = "default";

    /** A calendar stating nothing of what the user may do with it. */
    public Calendar(
            String id,
            String name,
            String url,
            String description,
            String color,
            String role,
            boolean writable,
            Boolean vtodo) {
        this(id, name, url, description, color, role, writable, null, vtodo, null);
    }

    /** A calendar stating no component set. */
    public Calendar(
            String id,
            String name,
            String url,
            String description,
            String color,
            String role,
            boolean writable) {
        this(id, name, url, description, color, role, writable, null, null, null);
    }

    static Calendar from(JSONObject calendar) {
        return new Calendar(
                Json.string(calendar, "id"),
                Json.string(calendar, "name"),
                Json.string(calendar, "url"),
                Json.optString(calendar, "description"),
                Json.optString(calendar, "color"),
                calendar.optString("role"),
                calendar.optBoolean("writable", true),
                calendar.has("vevent") ? calendar.optBoolean("vevent") : null,
                calendar.has("vtodo") ? calendar.optBoolean("vtodo") : null,
                calendar.has("rights")
                        ? CalendarRights.from(Json.object(calendar, "rights"))
                        : null);
    }
}
