package org.pimalaya.sync;

import android.content.Context;
import android.util.Log;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.locks.ReentrantLock;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.calendar.CalendarFacts;
import org.pimalaya.calendar.CalendarRows;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.calendar.PhoneCalendars;
import org.pimalaya.client.Calendar;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.CalendarPerson;
import org.pimalaya.client.CalendarRights;
import org.pimalaya.client.PimalayaException;
import org.pimalaya.client.Transport;
import org.pimalaya.pimdir.DefaultCollection;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirSummary;

/**
 * Changes an account's calendars themselves on their server.
 *
 * <p>Sent at once and never staged: a calendar is no item of the store, and
 * nothing of it changes on the phone before the server answered. One request
 * a change, then the account's calendars are listed again and the roster, the
 * phone's calendars, the filter and the default follow. A request whose
 * answer was lost is never sent again before a listing has told whether it
 * landed. Off the main thread.
 */
public final class CalendarChanges {
    /** One part of an edit, as the page says it was done. */
    public enum Part {
        CREATED,
        NAME,
        COLOR,
        PEOPLE
    }

    /**
     * A request whose answer never came, until a listing tells whether it
     * landed.
     *
     * @param known the calendars listed right before a create, by collection
     *     id, which tell the one it made; empty for any other request
     * @param name the name it created, null for any other request
     */
    public record Doubt(Set<String> known, String name) {}

    /**
     * What a save ended on.
     *
     * @param calendar the calendar saved, by collection id; null for a new one
     *     not created
     * @param done the parts that landed
     * @param left what did not
     * @param listed whether the calendars were listed since the last request,
     *     so that the roster stands as the server does
     * @param people who the calendar is shared with now, null when not read
     * @param gone whether the server no longer lists the calendar
     * @param doubt the request still in doubt, handed to the next save; null
     *     for none
     * @param failure what stopped it, null when everything landed
     */
    public record Saved(
            String calendar,
            Set<Part> done,
            CalendarEdit left,
            boolean listed,
            List<CalendarPerson> people,
            boolean gone,
            Doubt doubt,
            Exception failure) {}

    /** How a calendar let go ended. */
    public enum Ended {
        /** It left the server, or the user's list, then the phone. */
        GONE,
        /** A sync holds the store: nothing was sent. */
        BUSY,
        /** It owes changes to its server: nothing was sent. */
        OWING,
        /** The server kept it. */
        FAILED,
    }

    /**
     * What a deletion or a removal ended on.
     *
     * @param ended how it ended
     * @param unsure whether the request was lost and no listing told since
     *     whether it landed
     * @param failure what stopped it, null unless it failed
     */
    public record Removed(Ended ended, boolean unsure, Exception failure) {}

    private final Context context;
    private final SyncPasses passes;
    private final SyncPasses.Parts parts;
    private final CalendarClient client;
    private final PimdirAccount ids;

    /** The changes of the calendars {@code passes} sync. */
    public CalendarChanges(Context context, SyncPasses passes, SyncPasses.Parts parts) {
        this.context = context;
        this.passes = passes;
        this.parts = parts;
        this.client = parts.clients().calendar();
        this.ids = new PimdirAccount(context);
    }

    /**
     * Lists an account's calendars again, and who those the user shares are
     * shared with.
     */
    public void refresh(String email) throws Exception {
        try (Server server = new Server(email)) {
            for (Calendar calendar : server.list()) {
                if (calendar.rights() != null && calendar.rights().share()) {
                    server.people(calendar.url());
                }
            }
        }
    }

    /** Who a calendar is shared with, as its server lists them now. */
    public List<CalendarPerson> people(String email, String calendar) throws Exception {
        try (Server server = new Server(email)) {
            return server.people(server.urlOf(calendar));
        }
    }

    /**
     * Sends an edit of a calendar, a part at a time: its name, or the
     * calendar itself when {@code calendar} is null, its color, then each
     * person.
     *
     * <p>The first part refused stops the rest. The calendars are then listed
     * again either way, and what the listing shows landed is not left.
     *
     * @param doubt what an earlier save of it left in doubt, which has this
     *     one list first and send nothing when it cannot; null for none
     */
    public Saved save(String email, String calendar, CalendarEdit edit, Doubt doubt) {
        Save save = new Save(calendar, edit, doubt);
        ReentrantLock roster = passes.roster(email);
        roster.lock();
        try (Server server = new Server(email)) {
            save.run(server);
        } finally {
            roster.unlock();
        }
        return new Saved(
                save.calendar,
                Set.copyOf(save.done),
                save.left,
                save.listed,
                save.people,
                save.gone,
                save.doubt,
                save.failure);
    }

    /**
     * Deletes a calendar of the user's ({@code delete}), or takes someone
     * else's off their list; then it leaves the phone.
     *
     * <p>Under the process's sync lock, so no pass writes into the calendar as
     * it goes. Changes its server has not got are dropped with a calendar
     * deleted, as the question said; one that stays on its server waits until
     * it owes none, since dropping a move into it would leave the entry
     * nowhere.
     *
     * @param unsure whether an earlier removal ended {@link Removed#unsure},
     *     which has this one list first
     */
    public Removed remove(String email, String calendar, boolean delete, boolean unsure) {
        if (!parts.pimdir().locks().takeSync()) {
            return new Removed(Ended.BUSY, unsure, null);
        }
        ReentrantLock roster = passes.roster(email);
        roster.lock();
        try (Server server = new Server(email)) {
            if (!delete && parts.events().held(email, calendar).unsent() > 0) {
                return new Removed(Ended.OWING, unsure, null);
            }
            return remove(server, calendar, delete, unsure);
        } finally {
            roster.unlock();
            parts.pimdir().locks().releaseSync();
        }
    }

    private Removed remove(Server server, String calendar, boolean delete, boolean unsure) {
        String url = server.urlOf(calendar);
        try {
            if (unsure && !server.lists(url)) {
                forget(server.email, calendar);
                return new Removed(Ended.GONE, false, null);
            }
            server.send(
                    (transport, account) -> {
                        if (delete) {
                            client.deleteCalendar(transport, account, url);
                        } else {
                            client.unlistCalendar(transport, account, url);
                        }
                    });
        } catch (Exception error) {
            Log.w("pimalaya", "calendar not let go: " + calendar, error);
            try {
                if (server.lists(url)) {
                    return new Removed(Ended.FAILED, false, error);
                }
            } catch (Exception unread) {
                return new Removed(Ended.FAILED, unsure || lost(error), error);
            }
        }
        // NOTE: the server let it go, so it leaves the phone whether or not
        // the listing after it answers.
        try {
            server.list();
        } catch (Exception unread) {
            Log.w("pimalaya", "calendars not listed after a removal", unread);
        }
        forget(server.email, calendar);
        return new Removed(Ended.GONE, false, null);
    }

    /** Drops a calendar that is gone, and what the app kept of it. */
    private void forget(String email, String calendar) {
        parts.events().drop(calendar);
        MergedFilter.of(context, PimDomain.CALENDAR).forget(List.of(calendar));
        DefaultCollection.forget(context, email, PimdirSummary.CALENDAR, calendar);
        PhoneCalendars.forget(context, calendar);
        mirror();
    }

    /** Brings the phone's calendars in line with the roster. */
    private void mirror() {
        try {
            CalendarRows.reconcile(context, parts.pimdir());
        } catch (Exception error) {
            Log.w("pimalaya", "phone calendars failed", error);
        }
    }

    /**
     * Whether a failure leaves it unsaid if the request landed: no answer
     * came, or the server failed as it ran it.
     */
    private static boolean lost(Exception error) {
        Integer status = error instanceof PimalayaException failed ? failed.status : null;
        return status == null || status >= 500 && status != 501;
    }

    /** One request to the account's server. */
    private interface Request {
        void on(Transport transport, org.pimalaya.client.Account account) throws Exception;
    }

    /** One account's calendar server, its requests on one connection. */
    private final class Server implements AutoCloseable {
        private final String email;
        private final String account;
        private final Transport transport = new Transport();
        private final SyncPasses.Session session;

        Server(String email) {
            AccountEntry entry = AccountEntry.find(parts.accounts().loadAll(), email);
            this.email = email;
            this.account = ids.idOf(email);
            this.session = passes.session(entry, PimDomain.CALENDAR);
        }

        String urlOf(String calendar) {
            return PimdirAccount.nameOf(account, calendar);
        }

        String idOf(Calendar calendar) {
            return PimdirAccount.collectionId(account, calendar.url());
        }

        /** The calendars listed and kept, the phone's own following. */
        List<Calendar> list() throws Exception {
            List<Calendar> listed = passes.listCalendars(session, transport, email);
            mirror();
            return listed;
        }

        /** Whether the server still lists a calendar. */
        boolean lists(String url) throws Exception {
            return list().stream().anyMatch(calendar -> calendar.url().equals(url));
        }

        List<CalendarPerson> people(String url) throws Exception {
            List<CalendarPerson> people =
                    session.call(server -> client.listPeople(transport, server, url));
            CalendarFacts.people(
                    context, PimdirAccount.collectionId(account, url), people.size());
            return people;
        }

        void send(Request request) throws Exception {
            session.call(
                    server -> {
                        request.on(transport, server);
                        return null;
                    });
        }

        @Override
        public void close() {
            transport.close();
        }
    }

    /** One save under way. */
    private final class Save {
        private final Set<Part> done = new HashSet<>();
        private String calendar;
        private CalendarEdit left;
        private boolean listed;
        private List<CalendarPerson> people;
        private boolean gone;
        private Doubt doubt;
        private Exception failure;

        /** Whether a request went out, answered or not. */
        private boolean asked;

        Save(String calendar, CalendarEdit edit, Doubt doubt) {
            this.calendar = calendar;
            this.left = edit;
            this.doubt = doubt;
        }

        void run(Server server) {
            try {
                if (doubt != null) {
                    settle(server);
                }
                if (!gone) {
                    send(server);
                }
            } catch (Exception error) {
                Log.w("pimalaya", "calendar not saved", error);
                failure = error;
            }
            if (asked) {
                try {
                    settle(server);
                } catch (Exception unread) {
                    Log.w("pimalaya", "calendars not listed after a save", unread);
                }
            }
            if (left.isEmpty() && calendar != null) {
                failure = null;
            }
        }

        /** Sends each part left, in its order. */
        private void send(Server server) throws Exception {
            if (calendar == null) {
                Set<String> known = new HashSet<>();
                for (Calendar held : server.list()) {
                    known.add(server.idOf(held));
                }
                ask(
                        server,
                        new Doubt(Set.copyOf(known), left.name()),
                        (transport, account) -> {
                            Calendar created =
                                    client.createCalendar(
                                            transport, account, left.name(), left.tasks());
                            calendar = server.idOf(created);
                        });
                left = left.named();
                done.add(Part.CREATED);
            }
            String url = server.urlOf(calendar);
            if (left.name() != null) {
                ask(
                        server,
                        (transport, account) ->
                                client.renameCalendar(transport, account, url, left.name()));
                left = left.named();
                done.add(Part.NAME);
            }
            if (left.color() != null) {
                ask(
                        server,
                        (transport, account) ->
                                client.recolorCalendar(transport, account, url, left.color()));
                left = left.colored();
                done.add(Part.COLOR);
            }
            for (CalendarEdit.Person person : left.people()) {
                ask(server, (transport, account) -> share(transport, account, url, person));
                left = left.without(person);
                done.add(Part.PEOPLE);
            }
        }

        private void ask(Server server, Request request) throws Exception {
            ask(server, new Doubt(Set.of(), null), request);
        }

        /** Sends one request, {@code lost} in doubt until it is answered. */
        private void ask(Server server, Doubt lost, Request request) throws Exception {
            asked = true;
            listed = false;
            doubt = lost;
            try {
                server.send(request);
            } catch (Exception error) {
                if (!lost(error)) {
                    doubt = null;
                }
                throw error;
            }
            doubt = null;
        }

        private void share(
                Transport transport,
                org.pimalaya.client.Account account,
                String url,
                CalendarEdit.Person person) {
            if (person.id() == null) {
                client.shareCalendar(transport, account, url, person.address(), person.role());
            } else if (person.role() == null) {
                client.unshareCalendar(transport, account, url, person.id());
            } else {
                client.changeRole(transport, account, url, person.id(), person.role());
            }
        }

        /**
         * Lists again, and takes out of what is left what shows done.
         *
         * <p>A create not found stays in doubt, a server possibly listing late
         * what it took: the next save looks for it again.
         */
        private void settle(Server server) throws Exception {
            Calendar found = find(server);
            listed = true;
            if (found == null) {
                gone = calendar != null && !done.contains(Part.CREATED);
                return;
            }
            doubt = null;
            if (calendar == null) {
                calendar = server.idOf(found);
                done.add(Part.CREATED);
            }
            if (found.name().equals(left.name())) {
                left = left.named();
                done.add(Part.NAME);
            }
            if (left.color() != null && left.color().equalsIgnoreCase(found.color())) {
                left = left.colored();
                done.add(Part.COLOR);
            }
            CalendarRights rights = found.rights();
            if (rights != null && rights.share()) {
                people = server.people(found.url());
                for (CalendarEdit.Person person : left.people()) {
                    if (stands(person)) {
                        left = left.without(person);
                        done.add(Part.PEOPLE);
                    }
                }
            }
        }

        /**
         * The calendar saved as the server lists it, null for none: for a
         * create in doubt, the calendar of its name it was not known with.
         */
        private Calendar find(Server server) throws Exception {
            for (Calendar held : server.list()) {
                String id = server.idOf(held);
                boolean found =
                        calendar != null
                                ? calendar.equals(id)
                                : doubt != null
                                        && held.name().equals(doubt.name())
                                        && !doubt.known().contains(id)
                                        && !EventStore.isTaskList(held.url());
                if (found) {
                    return held;
                }
            }
            return null;
        }

        /** Whether a person already stands as the edit asks. */
        private boolean stands(CalendarEdit.Person person) {
            for (CalendarPerson held : people) {
                if (held.address().equalsIgnoreCase(person.address())) {
                    return person.role() != null && person.role().wire().equals(held.role());
                }
            }
            return person.role() == null;
        }
    }
}
