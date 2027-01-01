package org.pimalaya.sync;

import java.util.ArrayList;
import java.util.List;
import org.pimalaya.client.CalendarRole;

/**
 * What a calendar's page asks to change, each part sent on its own ({@link
 * CalendarChanges}).
 *
 * @param name its name, null to leave it
 * @param color its color, a {@code #RRGGBB}, null to leave it
 * @param people the people added, changed and removed
 * @param tasks whether a calendar being created holds tasks rather than
 *     events, no change of its own
 */
public record CalendarEdit(String name, String color, List<Person> people, boolean tasks) {
    /** An edit asking nothing. */
    public static final CalendarEdit NONE = new CalendarEdit(null, null, List.of());

    /** An edit of a calendar whose type is not asked. */
    public CalendarEdit(String name, String color, List<Person> people) {
        this(name, color, people, false);
    }

    /**
     * One person's change.
     *
     * @param id what the server names their access by, null for one added
     * @param address the address the calendar is shared with
     * @param role what they may do from now on, null to take it away
     */
    public record Person(String id, String address, CalendarRole role) {}

    /** Whether it asks nothing. */
    public boolean isEmpty() {
        return name == null && color == null && people.isEmpty();
    }

    CalendarEdit named() {
        return new CalendarEdit(null, color, people, tasks);
    }

    CalendarEdit colored() {
        return new CalendarEdit(name, null, people, tasks);
    }

    CalendarEdit without(Person person) {
        List<Person> left = new ArrayList<>(people);
        left.remove(person);
        return new CalendarEdit(name, color, List.copyOf(left), tasks);
    }
}
