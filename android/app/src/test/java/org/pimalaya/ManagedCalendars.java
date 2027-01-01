package org.pimalaya;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.pimalaya.client.Account;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.Calendar;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.CalendarPerson;
import org.pimalaya.client.CalendarRights;
import org.pimalaya.client.CalendarRole;
import org.pimalaya.client.Event;
import org.pimalaya.client.EventDelta;
import org.pimalaya.client.EventRef;
import org.pimalaya.client.PimalayaException;
import org.pimalaya.client.Transport;

/**
 * The calendars of a few accounts, as the bridge answers for them: what is
 * asked is recorded, and one change can be refused or have its answer lost.
 * Those of the Google one are the default, its listings alone counted, held
 * back or failed.
 */
final class ManagedCalendars extends CalendarClient {
    static final String EMAIL = "alex@gmail.com";

    /** The account's base, its calendars under it. */
    static final String BASE = AccountClient.googleBase(EMAIL);

    /** The calendars of every account by address, as the servers have them. */
    final Map<String, Calendar> calendars = new LinkedHashMap<>();

    /** Who each is shared with, by its address. */
    final Map<String, List<CalendarPerson>> people = new LinkedHashMap<>();

    /** Each calendar's events by id, as iCalendar. */
    final Map<String, Map<String, String>> events = new LinkedHashMap<>();

    /** The changes asked, in order, "list" and the people read left out. */
    final List<String> asked = new ArrayList<>();

    /** The change refused, by its verb, null for none. */
    String refused;

    /** The change whose answer is lost once it landed, null for none. */
    String lost;

    /** Whether the calendars cannot be listed. */
    boolean unlistable;

    /** Whether the lost answer takes the connection with it, listings too. */
    boolean cut;

    /** How many times the calendars were listed. */
    int listings;

    /** Told once a listing is read and before it is answered, when set. */
    CountDownLatch read;

    /** Awaited before that listing is answered. */
    CountDownLatch answer;

    static String url(String id) {
        return BASE + "/" + id;
    }

    static CalendarRights owned(boolean primary) {
        return new CalendarRights(
                "owner", primary, true, null, true, true, !primary, false, true);
    }

    static CalendarRights sharedBy(String owner, String access) {
        return new CalendarRights(access, false, false, owner, true, true, false, true, false);
    }

    /** The user's own on a server whose people the bridge does not list. */
    static CalendarRights unshared(boolean primary) {
        return new CalendarRights(
                "", primary, true, null, true, true, !primary, false, false);
    }

    void add(String id, String name, String color, boolean writable, CalendarRights rights) {
        add(url(id), id, name, color, writable, rights);
    }

    /** Adds a calendar of any account, at {@code url} under its base. */
    void add(
            String url,
            String id,
            String name,
            String color,
            boolean writable,
            CalendarRights rights) {
        String role = rights != null && rights.primary() ? Calendar.DEFAULT : "";
        calendars.put(
                url,
                new Calendar(id, name, url, null, color, role, writable, null, null, rights));
    }

    /** The calendars of the account at {@code base}. */
    List<Calendar> of(String base) {
        List<Calendar> own = new ArrayList<>();
        for (Calendar calendar : calendars.values()) {
            if (calendar.url().startsWith(base)) {
                own.add(calendar);
            }
        }
        return own;
    }

    void event(String id, String uid) {
        events.computeIfAbsent(url(id), url -> new LinkedHashMap<>())
                .put(
                        uid,
                        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//test//EN\r\n"
                                + "BEGIN:VEVENT\r\nUID:" + uid + "\r\nDTSTAMP:20261101T090000Z\r\n"
                                + "DTSTART:20261120T120000Z\r\nDTEND:20261120T130000Z\r\n"
                                + "SUMMARY:" + uid + "\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n");
    }

    @Override
    public List<Calendar> listCalendars(Transport transport, Account account) {
        if (!account.baseUrl.equals(BASE)) {
            synchronized (this) {
                if (unlistable) {
                    throw new PimalayaException("connection reset");
                }
                return of(account.baseUrl);
            }
        }
        List<Calendar> listed;
        CountDownLatch answered;
        synchronized (this) {
            listings++;
            if (unlistable) {
                throw new PimalayaException("connection reset");
            }
            listed = of(BASE);
            answered = answer;
            answer = null;
        }
        if (answered != null) {
            read.countDown();
            try {
                answered.await();
            } catch (InterruptedException error) {
                throw new PimalayaException("interrupted");
            }
        }
        return listed;
    }

    /** Records a change, refused before {@code landing} or lost after it. */
    private synchronized void change(String verb, String detail, Runnable landing) {
        asked.add(verb + " " + detail);
        if (verb.equals(refused)) {
            throw new PimalayaException("The server says no", 403, true);
        }
        landing.run();
        if (verb.equals(lost)) {
            lost = null;
            unlistable = cut;
            throw new PimalayaException("connection reset");
        }
    }

    private void put(String url, String name, String color) {
        Calendar held = calendars.get(url);
        calendars.put(
                url,
                new Calendar(
                        held.id(), name, url, null, color, held.role(), held.writable(),
                        held.vevent(), held.vtodo(), held.rights()));
    }

    /** The last segment of an address, a CalDAV one ending in a slash. */
    private static String idOf(String url) {
        String path = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
        return path.substring(path.lastIndexOf('/') + 1);
    }

    /** Has a calendar hold events alone, or tasks alone. */
    void type(String url, boolean tasks) {
        Calendar held = calendars.get(url);
        calendars.put(
                url,
                new Calendar(
                        held.id(), held.name(), url, null, held.color(), held.role(),
                        held.writable(), !tasks, tasks, held.rights()));
    }

    @Override
    public Calendar createCalendar(
            Transport transport, Account account, String name, boolean tasks) {
        String id = "new" + (of(account.baseUrl).size() + 1);
        boolean dav = account.baseUrl.startsWith("https://");
        String url = dav ? account.baseUrl + id + "/" : account.baseUrl + "/" + id;
        CalendarRights rights = account.baseUrl.equals(BASE) ? owned(false) : unshared(false);
        change(
                "create",
                tasks ? name + " for tasks" : name,
                () -> {
                    add(url, id, name, dav ? null : "#9fe1e7", true, rights);
                    if (dav) {
                        type(url, tasks);
                    }
                });
        return calendars.get(url);
    }

    @Override
    public void renameCalendar(Transport transport, Account account, String url, String name) {
        change("rename", idOf(url) + " " + name, () -> put(url, name, calendars.get(url).color()));
    }

    @Override
    public void recolorCalendar(Transport transport, Account account, String url, String color) {
        change(
                "recolor",
                idOf(url) + " " + color,
                () -> put(url, calendars.get(url).name(), color));
    }

    @Override
    public void deleteCalendar(Transport transport, Account account, String url) {
        change("delete", idOf(url), () -> calendars.remove(url));
    }

    @Override
    public void unlistCalendar(Transport transport, Account account, String url) {
        change("unlist", idOf(url), () -> calendars.remove(url));
    }

    @Override
    public synchronized List<CalendarPerson> listPeople(
            Transport transport, Account account, String url) {
        return List.copyOf(people.getOrDefault(url, List.of()));
    }

    @Override
    public void shareCalendar(
            Transport transport, Account account, String url, String address, CalendarRole role) {
        change(
                "share",
                idOf(url) + " " + address + " " + role.wire(),
                () -> grant(url, address, role));
    }

    void grant(String url, String address, CalendarRole role) {
        List<CalendarPerson> held = new ArrayList<>(people.getOrDefault(url, List.of()));
        held.removeIf(person -> person.address().equals(address));
        held.add(new CalendarPerson("user:" + address, address, role.wire(), false));
        people.put(url, held);
    }

    @Override
    public void changeRole(
            Transport transport, Account account, String url, String person, CalendarRole role) {
        change(
                "role",
                idOf(url) + " " + person + " " + role.wire(),
                () -> grant(url, person.substring("user:".length()), role));
    }

    @Override
    public void unshareCalendar(
            Transport transport, Account account, String url, String person) {
        change(
                "unshare",
                idOf(url) + " " + person,
                () -> {
                    List<CalendarPerson> held = new ArrayList<>(people.get(url));
                    held.removeIf(one -> one.id().equals(person));
                    people.put(url, held);
                });
    }

    @Override
    public EventDelta syncEvents(
            Transport transport, Account account, String calendarUrl, String cursor) {
        List<EventRef> changed = new ArrayList<>();
        List<Event> bodies = new ArrayList<>();
        for (Map.Entry<String, String> event :
                events.getOrDefault(calendarUrl, Map.of()).entrySet()) {
            changed.add(new EventRef(event.getKey(), "e1"));
            bodies.add(new Event(event.getKey(), "e1", event.getValue()));
        }
        return new EventDelta(changed, bodies, List.of(), "t", cursor == null);
    }

    @Override
    public List<Event> multigetEvents(
            Transport transport, Account account, String calendarUrl, List<String> ids) {
        List<Event> read = new ArrayList<>();
        for (String id : ids) {
            String held = events.getOrDefault(calendarUrl, Map.of()).get(id);
            if (held != null) {
                read.add(new Event(id, "e1", held));
            }
        }
        return read;
    }
}
