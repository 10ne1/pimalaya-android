package org.pimalaya.client;

/** What a person a calendar is shared with may do, the least first. */
public enum CalendarRole {
    /** Sees when the user is busy, nothing else. */
    FREE_BUSY("freeBusyReader"),
    /** Sees the events. */
    READ("reader"),
    /** Changes the events. */
    WRITE("writer"),
    /** Changes the events and who the calendar is shared with. */
    MANAGE("owner");

    private final String wire;

    CalendarRole(String wire) {
        this.wire = wire;
    }

    /** The role as the server spells it. */
    public String wire() {
        return wire;
    }

    /** The role a server spells {@code wire}, null for one the app has not. */
    public static CalendarRole of(String wire) {
        for (CalendarRole role : values()) {
            if (role.wire.equals(wire)) {
                return role;
            }
        }
        return null;
    }
}
