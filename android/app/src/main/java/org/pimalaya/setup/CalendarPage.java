package org.pimalaya.setup;

import android.app.AlertDialog;
import android.util.TypedValue;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import org.pimalaya.R;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.calendar.CalendarFacts;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Account;
import org.pimalaya.client.CalendarPerson;
import org.pimalaya.client.CalendarRights;
import org.pimalaya.client.CalendarRole;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.sync.CalendarChanges;
import org.pimalaya.sync.CalendarEdit;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Hue;
import org.pimalaya.ui.ItemBar;
import org.pimalaya.ui.ItemPage;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.Picker;
import org.pimalaya.ui.Sections;
import org.pimalaya.ui.SelectionBar;

/**
 * The page of a calendar, or of one being created, over its account's
 * settings.
 *
 * <p>It offers what the calendar's server lets the user do with it ({@link
 * CalendarRights}) and nothing else. What is changed is held apart from what
 * the server has, and sent when Save is tapped ({@link CalendarChanges}): a
 * part refused stays on the page over what the server has by then.
 */
public final class CalendarPage implements ItemPage {
    /** The hue a new calendar starts with. */
    private static final Hue NEW = Hue.BLUE;

    private final Host host;
    private final EventStore events;

    /** The activity's live account list. */
    private final List<AccountEntry> accounts;

    private final SyncCoordinator sync;
    private final CalendarChanges changes;
    private final SetupShell shell;
    private final Sections sections;
    private final ItemBar bar;

    /** Hears the account's address once the page is left. */
    public Consumer<String> closed = email -> {};

    private String email;

    /** The screen the page goes back to. */
    private int cameFrom = Panels.ACCOUNT;

    /** Counts the openings, so an answer for an earlier one is dropped. */
    private int opening;

    /** The calendar's collection id, null while it is being created. */
    private String calendar;

    /**
     * What the user may do with it, null while it is being created and until
     * a listing says it.
     */
    private CalendarRights rights;

    /**
     * Whether a new calendar is asked its type, events or tasks, which its
     * server sets for good.
     */
    private boolean typed;

    /** Whether a new calendar holds tasks rather than events. */
    private boolean tasks;

    /** Its name and hue as its server has them. */
    private String name;

    private Hue hue;

    /** Who it is shared with as its server has them, null until read. */
    private List<CalendarPerson> people;

    /** Whether reading {@link #people} failed. */
    private boolean unread;

    /** What was changed and not sent: null for a name or hue left as is. */
    private String newName;

    private Hue newHue;

    /** The people added, changed and removed, by lowercase address. */
    private final Map<String, CalendarEdit.Person> newPeople = new LinkedHashMap<>();

    /** What the last save left in doubt. */
    private CalendarChanges.Doubt doubt;

    /** Whether the last deletion or removal was left in doubt. */
    private boolean unsure;

    /** The page over the calendars {@code sync} passes over. */
    public CalendarPage(
            Host host,
            SyncPasses.Parts parts,
            List<AccountEntry> accounts,
            SyncCoordinator sync,
            SetupShell shell) {
        this.host = host;
        this.events = parts.events();
        this.accounts = accounts;
        this.sync = sync;
        this.changes = new CalendarChanges(host, sync.passes(), parts);
        this.shell = shell;
        this.sections = Sections.lines(host, host.findViewById(R.id.calendar_page));
        this.bar =
                new ItemBar(
                        host,
                        host.findViewById(R.id.calendar_page_save),
                        host.findViewById(R.id.calendar_page_actions),
                        this);
        host.findViewById(R.id.calendar_page_back).setOnClickListener(view -> leave());
    }

    /** The page's bar, which asks before the page is left. */
    public ItemBar bar() {
        return bar;
    }

    /** Opens the page of an account's calendar, null for a new one. */
    public void open(String email, String calendar) {
        this.email = email;
        this.calendar = calendar;
        opening++;
        cameFrom = host.screen;
        people = null;
        unread = false;
        newName = null;
        newHue = null;
        newPeople.clear();
        doubt = null;
        unsure = false;
        name = "";
        hue = NEW;
        rights = null;
        typed = calendar == null && types();
        tasks = false;
        read();
        bar.busy(false);
        render();
        host.openOverlay(Panels.CALENDAR_PAGE);
        readPeople();
    }

    /** Leaves the page by its back, asking first when it would lose changes. */
    public void leave() {
        bar.leave(this::close);
    }

    /** Closes the page, its changes lost. */
    public void close() {
        opening++;
        host.closeOverlay(Panels.CALENDAR_PAGE);
        host.screen = cameFrom;
        host.applyChrome(cameFrom);
        closed.accept(email);
    }

    /** Reads what the last listing said of the calendar; false for nothing. */
    private boolean read() {
        for (PimdirCollections.Stored stored : sync.passes().collectionsOf(PimDomain.CALENDAR)) {
            if (stored.id.equals(calendar)) {
                name = stored.name;
                hue = Hue.of(stored.id, stored.color);
                rights = CalendarFacts.rights(host, stored.id);
                return true;
            }
        }
        return false;
    }

    /** Whether the account's server creates a calendar to a type. */
    private boolean types() {
        AccountEntry account = AccountEntry.find(accounts, email);
        Account server = account == null ? null : account.server(PimDomain.CALENDAR);
        return server != null && server.info().typesCalendars();
    }

    private boolean shares() {
        return rights != null && rights.share();
    }

    /** Reads who the calendar is shared with from its server. */
    private void readPeople() {
        if (!shares()) {
            return;
        }
        int asked = opening;
        unread = false;
        host.background(
                host.interactive,
                () -> changes.people(email, calendar),
                read -> {
                    if (asked == opening) {
                        people = read;
                        render();
                    }
                },
                error -> {
                    if (asked == opening) {
                        unread = true;
                        render();
                    }
                });
    }

    private String shownName() {
        return newName == null ? name : newName;
    }

    private Hue shownHue() {
        return newHue == null ? hue : newHue;
    }

    /** What a save would send; a new calendar's color always. */
    private CalendarEdit edit() {
        Hue sent = calendar == null ? shownHue() : newHue;
        return new CalendarEdit(
                newName,
                sent == null ? null : sent.color,
                List.copyOf(newPeople.values()),
                tasks);
    }

    private void render() {
        sections.clear();
        boolean renames = rights == null || rights.rename();
        boolean recolors = rights == null || rights.recolor();
        String shown = shownName();
        sections.section(
                R.string.item_name,
                R.drawable.ic_domain_calendar,
                List.of(
                        sections.row(
                                host.getString(R.string.item_name),
                                shown.isEmpty() ? host.getString(R.string.event_unset) : shown,
                                null,
                                renames ? this::pickName : null)),
                null,
                false);

        if (typed && calendar == null) {
            // NOTE: one whose answer was lost may be there with its type, so
            // another is no longer taken.
            sections.section(
                    R.string.calendar_type,
                    R.drawable.ic_section_label,
                    List.of(
                            sections.row(
                                    host.getString(R.string.calendar_type),
                                    host.getString(typeOf(tasks)),
                                    null,
                                    doubt == null ? this::pickType : null)),
                    null,
                    false);
        }

        LinearLayout color =
                (LinearLayout)
                        sections.row(
                                host.getString(R.string.calendar_color),
                                host.getString(shownHue().label),
                                null,
                                recolors ? this::pickHue : null);
        View disc = new View(host);
        disc.setBackground(shownHue().disc(host));
        // NOTE: the disc is inset, so 36dp draws 32.
        LinearLayout.LayoutParams params =
                new LinearLayout.LayoutParams(host.dp(36), host.dp(36));
        params.setMarginStart(host.dp(12));
        color.addView(disc, params);
        sections.section(
                R.string.calendar_color,
                R.drawable.ic_section_color,
                List.of(color),
                null,
                false);

        sections.section(
                R.string.calendar_people, R.drawable.ic_section_group, peopleRows(), null, false);
        String note = yoursAlone();
        if (note != null) {
            sections.section(0, 0, List.of(noteRow(note)), null, false);
        }
        bar.draw();
    }

    /** Who the calendar is shared with, what was changed of it over it. */
    private List<View> peopleRows() {
        List<View> rows = new ArrayList<>();
        if (!shares()) {
            return rows;
        }
        if (people == null) {
            rows.add(
                    unread
                            ? sections.row(
                                    host.getString(R.string.calendar_people_unread),
                                    host.getString(R.string.calendar_people_retry),
                                    null,
                                    () -> {
                                        readPeople();
                                        render();
                                    })
                            : sections.row(
                                    host.getString(R.string.calendar_people_reading),
                                    null,
                                    null,
                                    null));
        } else {
            for (CalendarPerson person : people) {
                CalendarEdit.Person changed = newPeople.get(key(person.address()));
                CalendarRole role = CalendarRole.of(person.role());
                if (changed == null) {
                    rows.add(
                            personRow(
                                    person.address(),
                                    role,
                                    person.fixed() || role == null ? null : person));
                } else if (changed.role() != null) {
                    rows.add(personRow(person.address(), changed.role(), person));
                }
            }
        }
        for (CalendarEdit.Person added : newPeople.values()) {
            if (held(added.address()) == null && added.role() != null) {
                rows.add(
                        personRow(
                                added.address(),
                                added.role(),
                                new CalendarPerson(added.id(), added.address(), "", false)));
            }
        }
        return rows;
    }

    /** A person's row, opening {@code opened} when they can be changed. */
    private View personRow(String address, CalendarRole role, CalendarPerson opened) {
        return sections.row(
                address,
                host.getString(CalendarDialogs.roleOf(role)),
                null,
                opened == null
                        ? null
                        : () ->
                                CalendarDialogs.person(
                                        host,
                                        address,
                                        role,
                                        picked -> change(opened.id(), address, picked)));
    }

    /**
     * Whose calendar it is, and what changed here is the user's alone; null
     * for one of theirs, or when nothing is known of it.
     */
    private String yoursAlone() {
        if (rights == null || rights.owned()) {
            return null;
        }
        String owner = rights.owner();
        if (!rights.rename()) {
            return owner == null
                    ? host.getString(R.string.calendar_shared_with_you)
                    : host.getString(R.string.calendar_shared_by, owner);
        }
        if (owner == null) {
            return host.getString(
                    rights.recolor()
                            ? R.string.calendar_yours_alone
                            : R.string.calendar_name_yours_alone);
        }
        return host.getString(
                rights.recolor()
                        ? R.string.calendar_shared_note
                        : R.string.calendar_shared_name_note,
                owner);
    }

    private View noteRow(String text) {
        TextView note = new TextView(host);
        note.setText(text);
        note.setTextColor(host.resolveColor(android.R.attr.textColorSecondary));
        note.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        note.setPaddingRelative(
                host.getResources().getDimensionPixelSize(R.dimen.section_text),
                host.dp(12),
                host.dp(16),
                host.dp(12));
        return note;
    }

    private void pickName() {
        CalendarDialogs.name(
                host,
                shownName(),
                typed -> {
                    newName = typed.equals(name) ? null : typed;
                    render();
                });
    }

    private static int typeOf(boolean tasks) {
        return tasks ? R.string.tasks_title : R.string.calendar_events;
    }

    private void pickType() {
        Picker.one(
                host,
                R.string.calendar_type,
                List.of(false, true),
                offered -> host.getString(typeOf(offered)),
                picked -> {
                    tasks = picked;
                    render();
                });
    }

    private void pickHue() {
        Picker.one(
                host,
                R.string.calendar_color,
                List.of(Hue.values()),
                offered -> host.getString(offered.label),
                offered -> offered.disc(host),
                shownHue(),
                picked -> {
                    newHue = picked == hue ? null : picked;
                    render();
                });
    }

    private static String key(String address) {
        return address.toLowerCase(Locale.ROOT);
    }

    /** The person the server has at an address, null for none. */
    private CalendarPerson held(String address) {
        if (people != null) {
            for (CalendarPerson person : people) {
                if (key(person.address()).equals(key(address))) {
                    return person;
                }
            }
        }
        return null;
    }

    private void pickPerson() {
        CalendarDialogs.share(
                host,
                typed -> {
                    CalendarPerson person = held(typed);
                    return !key(typed).equals(key(email)) && (person == null || !person.fixed());
                },
                (address, role) -> {
                    CalendarPerson person = held(address);
                    change(person == null ? null : person.id(), address, role);
                });
    }

    /** Holds what a person may do from now on, {@code role} null for none. */
    private void change(String id, String address, CalendarRole role) {
        CalendarPerson person = held(address);
        boolean same =
                person == null
                        ? id == null && role == null
                        : role != null && role.wire().equals(person.role());
        if (same) {
            newPeople.remove(key(address));
        } else {
            newPeople.put(key(address), new CalendarEdit.Person(id, address, role));
        }
        render();
    }

    @Override
    public List<SelectionBar.Action> actions(SelectionBar.State state) {
        List<SelectionBar.Action> actions = new ArrayList<>();
        if (rights == null) {
            return actions;
        }
        if (rights.delete()) {
            actions.add(
                    new SelectionBar.Action(
                            R.drawable.ic_delete_bar, R.string.action_delete, state, this::delete));
        } else if (rights.unlist()) {
            actions.add(
                    new SelectionBar.Action(
                            R.drawable.ic_playlist_remove,
                            R.string.calendar_unlist,
                            state,
                            this::unlist));
        }
        if (rights.share()) {
            // NOTE: greyed until the people are read, which tell whether an
            // address typed is there already.
            actions.add(
                    new SelectionBar.Action(
                            R.drawable.ic_person_add,
                            R.string.calendar_person,
                            R.string.calendar_person_spoken,
                            people == null ? SelectionBar.State.OFF : state,
                            this::addField));
        }
        return actions;
    }

    @Override
    public boolean deletable() {
        return rights != null && rights.delete();
    }

    @Override
    public boolean extensible() {
        return shares();
    }

    @Override
    public boolean writable() {
        return rights == null || rights.rename() || rights.recolor() || rights.share();
    }

    @Override
    public boolean settled() {
        return true;
    }

    @Override
    public boolean savable() {
        return calendar == null ? !shownName().isEmpty() : !edit().isEmpty();
    }

    @Override
    public boolean unsaved() {
        return newName != null
                || newHue != null
                || !newPeople.isEmpty()
                || calendar == null && tasks;
    }

    @Override
    public void addField() {
        pickPerson();
    }

    /** Says why nothing was sent, or what stopped it, the page staying. */
    private void notice(String message) {
        new AlertDialog.Builder(host, R.style.AppNotice)
                .setTitle(R.string.error_title)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, null)
                .show();
    }

    /** Whether the server can be asked now; says so when it cannot. */
    private boolean reachable() {
        if (sync.online()) {
            return true;
        }
        notice(host.getString(R.string.calendar_offline));
        return false;
    }

    @Override
    public void save() {
        if (!reachable()) {
            return;
        }
        CalendarEdit sent = edit();
        CalendarChanges.Doubt held = doubt;
        int asked = opening;
        bar.busy(true);
        host.background(
                host.interactive,
                () -> changes.save(email, calendar, sent, held),
                saved -> {
                    if (!saved.done().isEmpty() || saved.gone()) {
                        if (saved.done().contains(CalendarChanges.Part.CREATED)) {
                            show(saved.calendar());
                        }
                        shell.filterChanged();
                    }
                    if (asked == opening) {
                        saved(saved, sent);
                    }
                },
                error -> {
                    if (asked == opening) {
                        bar.busy(false);
                        host.showError(error, R.string.calendar_save_failed);
                    }
                });
    }

    /** Has a calendar just created show, its account hidden or not. */
    private void show(String created) {
        List<String> others = new ArrayList<>();
        for (PimdirCollections.Stored stored : sync.passes().collectionsOf(PimDomain.CALENDAR)) {
            if (stored.accountEmail.equals(email) && !stored.id.equals(created)) {
                others.add(stored.id);
            }
        }
        MergedFilter.of(host, PimDomain.CALENDAR).show(email, created, true, others);
    }

    /**
     * Leaves the page once everything landed; else stays on what the server
     * has now, what did not land still changed over it.
     */
    private void saved(CalendarChanges.Saved saved, CalendarEdit sent) {
        if (saved.gone()) {
            host.toast(host.getString(R.string.calendar_gone));
            close();
            return;
        }
        if (saved.failure() == null) {
            close();
            return;
        }

        CalendarEdit left = saved.left();
        calendar = saved.calendar();
        doubt = saved.doubt();
        if (!saved.listed() || !read()) {
            // NOTE: no listing says it yet, so what was answered stands.
            if (left.name() == null && sent.name() != null) {
                name = sent.name();
            }
            if (left.color() == null && sent.color() != null) {
                hue = Hue.of(calendar, sent.color());
            }
        }
        newName = left.name();
        newHue = left.color() == null ? null : Hue.of(calendar, left.color());
        newPeople.clear();
        for (CalendarEdit.Person person : left.people()) {
            newPeople.put(key(person.address()), person);
        }
        if (saved.people() != null) {
            people = saved.people();
        } else if (saved.done().contains(CalendarChanges.Part.PEOPLE)) {
            people = null;
            unread = true;
        }
        bar.busy(false);
        render();
        notice(why(saved));
    }

    /** What landed and what stopped the rest. */
    private String why(CalendarChanges.Saved saved) {
        String reason =
                saved.doubt() != null
                        ? host.getString(R.string.calendar_unsure)
                        : host.message(saved.failure(), R.string.calendar_save_failed);
        if (saved.done().isEmpty()) {
            return reason;
        }
        Map<CalendarChanges.Part, Integer> named = new EnumMap<>(CalendarChanges.Part.class);
        named.put(CalendarChanges.Part.CREATED, R.string.calendar_part_created);
        named.put(CalendarChanges.Part.NAME, R.string.calendar_part_name);
        named.put(CalendarChanges.Part.COLOR, R.string.calendar_part_color);
        named.put(CalendarChanges.Part.PEOPLE, R.string.calendar_part_people);
        List<String> landed = new ArrayList<>();
        for (Map.Entry<CalendarChanges.Part, Integer> part : named.entrySet()) {
            if (saved.done().contains(part.getKey())) {
                landed.add(host.getString(part.getValue()));
            }
        }
        return host.getString(R.string.calendar_save_partly, String.join(", ", landed), reason);
    }

    /** Asks, saying what goes with the calendar, then deletes it. */
    @Override
    public void delete() {
        int asked = opening;
        bar.busy(true);
        host.background(
                host.interactive,
                () -> events.held(email, calendar),
                held -> {
                    if (asked == opening) {
                        bar.busy(false);
                        confirmDelete(held);
                    }
                },
                error -> {
                    if (asked == opening) {
                        bar.busy(false);
                        host.showError(error, R.string.calendar_delete_failed);
                    }
                });
    }

    private void confirmDelete(EventStore.Held held) {
        new AlertDialog.Builder(host)
                .setTitle(host.getString(R.string.calendar_delete_confirm, name))
                .setMessage(lost(held))
                .setPositiveButton(R.string.action_delete, (dialog, which) -> remove(true))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** What a deletion takes: the events, for whom, and what is not sent. */
    private String lost(EventStore.Held held) {
        // NOTE: a calendar turned off is listed no more, so what the phone
        // holds of it may have fallen behind.
        boolean whole =
                held.whole() && MergedFilter.of(host, PimDomain.CALENDAR).ticked(email, calendar);
        boolean tasks = CalendarFacts.tasksAlone(host, calendar);
        String events;
        if (held.events() > 0) {
            int counted =
                    tasks ? R.plurals.calendar_delete_tasks : R.plurals.calendar_delete_events;
            int least =
                    tasks
                            ? R.plurals.calendar_delete_tasks_least
                            : R.plurals.calendar_delete_events_least;
            events = plural(whole ? counted : least, held.events());
        } else if (whole) {
            events = host.getString(R.string.calendar_delete_empty);
        } else {
            events =
                    host.getString(
                            tasks
                                    ? R.string.calendar_delete_tasks_unknown
                                    : R.string.calendar_delete_events_unknown);
        }

        // NOTE: a server whose people the app cannot list never has them
        // counted, so the question says it goes for them too.
        int shared = people != null ? people.size() : CalendarFacts.people(host, calendar);
        String message;
        if (shared < 0) {
            message = host.getString(R.string.calendar_delete_people_unknown, events);
        } else if (shared == 0) {
            message = host.getString(R.string.calendar_delete_alone, events);
        } else {
            message =
                    host.getResources()
                            .getQuantityString(
                                    R.plurals.calendar_delete_people, shared, shared, events);
        }
        return held.unsent() == 0
                ? message
                : message + "\n\n" + plural(R.plurals.calendar_delete_unsent, held.unsent());
    }

    private String plural(int plural, int count) {
        return host.getResources().getQuantityString(plural, count, count);
    }

    /** Asks, then takes someone else's calendar off the user's list. */
    private void unlist() {
        new AlertDialog.Builder(host)
                .setTitle(host.getString(R.string.calendar_unlist_confirm, name))
                .setMessage(R.string.calendar_unlist_message)
                .setPositiveButton(R.string.calendar_unlist, (dialog, which) -> remove(false))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private void remove(boolean delete) {
        if (!reachable()) {
            return;
        }
        int failed = delete ? R.string.calendar_delete_failed : R.string.calendar_unlist_failed;
        int asked = opening;
        boolean doubted = unsure;
        bar.busy(true);
        host.background(
                host.interactive,
                () -> changes.remove(email, calendar, delete, doubted),
                removed -> {
                    if (removed.ended() == CalendarChanges.Ended.GONE) {
                        shell.filterChanged();
                    }
                    if (asked == opening) {
                        unsure = removed.unsure();
                        removed(removed, failed);
                    }
                },
                error -> {
                    if (asked == opening) {
                        bar.busy(false);
                        host.showError(error, failed);
                    }
                });
    }

    private void removed(CalendarChanges.Removed removed, int failed) {
        bar.busy(false);
        switch (removed.ended()) {
            case GONE -> close();
            case BUSY -> host.toast(host.getString(R.string.sync_busy));
            case OWING -> notice(host.getString(R.string.calendar_unlist_owing));
            case FAILED ->
                    notice(
                            removed.unsure()
                                    ? host.getString(R.string.calendar_unsure)
                                    : host.message(removed.failure(), failed));
        }
    }
}
