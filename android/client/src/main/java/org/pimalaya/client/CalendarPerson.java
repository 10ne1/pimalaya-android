package org.pimalaya.client;

import org.json.JSONObject;

/**
 * One person, or group, a calendar is shared with (rs/calendar/manage.rs
 * {@code CalendarPerson}).
 *
 * @param id what its server names the grant by
 * @param address the address it is shared with
 * @param role the access granted, as the server spells it ({@link
 *     CalendarRole#of})
 * @param fixed whether the grant is shown and left as it is: a group's, or a
 *     role the app does not grant
 */
public record CalendarPerson(String id, String address, String role, boolean fixed) {
    static CalendarPerson from(JSONObject person) {
        return new CalendarPerson(
                Json.string(person, "id"),
                Json.string(person, "address"),
                person.optString("role"),
                person.optBoolean("fixed"));
    }
}
