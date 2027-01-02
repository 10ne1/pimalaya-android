package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.AlertDialog;
import android.content.Context;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ImageButton;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.calendar.CalendarList;
import org.pimalaya.calendar.CalendarParts;
import org.pimalaya.calendar.CalendarStager;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.Addressbook;
import org.pimalaya.client.Calendar;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Card;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.Flags;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.client.Task;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.task.TaskStore;
import org.pimalaya.task.TaskWrites;
import org.pimalaya.task.TasksList;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowAlertDialog;

/**
 * The pages of a contact, an entry and a task in the app itself: their bar,
 * what Add field reaches, and what leaving them asks.
 */
@RunWith(RobolectricTestRunner.class)
public class ItemPagesTest {
    private static final String EMAIL = "jane@example.com";
    private static final String DAV = "https://dav.example.com/cal/jane/";
    private static final String BOOK = "https://dav.example.com/card/jane/";

    private Context context;
    private MainActivity host;
    private PimdirDb pimdir;
    private EventStore events;
    private Clients clients;
    private CalendarParts parts;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        host = Robolectric.buildActivity(MainActivity.class).create().get();
        pimdir = App.of(context).pimdir();
        events = new EventStore(context, pimdir);
        clients =
                new Clients(
                        new AccountClient(), new ContactClient(), new CalendarClient(),
                        new MailClient(), new OfflineClient());
        parts = new CalendarParts(pimdir, clients, events);
    }

    @Test
    public void aTaskIsDeletedFromItsPage() throws Exception {
        openTask();
        assertEquals(List.of("Delete", "Add field"), bar(R.id.task_actions));

        press(R.id.task_actions, "Delete");
        answer(AlertDialog.BUTTON_NEGATIVE);
        assertEquals(Panels.TASK, host.screen);
        press(R.id.task_actions, "Delete");
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();

        assertEquals(Panels.TASKS, host.screen);
        assertEquals(0, new TaskStore(parts).load(context).size());
    }

    @Test
    public void aTaskLeftUnchangedAsksNothingAndAChangedOneDoes() throws Exception {
        openTask();
        assertFalse(save(R.id.task_save).isEnabled());
        host.onBackPressed();
        settle();
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        assertEquals(Panels.TASKS, host.screen);

        openTask();
        type(R.id.task_page, R.string.event_field_summary, "Call Ann today");
        assertTrue(save(R.id.task_save).isEnabled());
        host.onBackPressed();
        assertAsked(Panels.TASK);
        answer(AlertDialog.BUTTON_POSITIVE);
        assertEquals(Panels.TASKS, host.screen);
        assertEquals("Call Ann", new TaskStore(parts).load(context).get(0).full().summary());
    }

    @Test
    public void aValueTypedThenTakenBackLeavesNothingToSave() throws Exception {
        openTask();
        type(R.id.task_page, R.string.event_field_summary, "Call Bob");
        type(R.id.task_page, R.string.event_field_summary, "Call Ann");

        assertFalse(save(R.id.task_save).isEnabled());
    }

    @Test
    public void aNewTaskHasNoDeleteAndSavesOnceNamed() throws Exception {
        calendar();
        host.taskPage.openNew(Panels.TASKS);
        settle();

        assertEquals(List.of("Add field"), bar(R.id.task_actions));
        assertFalse(save(R.id.task_save).isEnabled());
        type(R.id.task_page, R.string.event_field_summary, "Buy bread");
        save(R.id.task_save).performClick();
        settle();

        assertEquals("Buy bread", new TaskStore(parts).load(context).get(0).full().summary());
    }

    @Test
    public void addFieldReachesEveryFieldATaskLacks() throws Exception {
        openTask();
        press(R.id.task_actions, "Add field");

        for (int field :
                new int[] {
                    R.string.task_field_notes,
                    R.string.event_field_priority,
                    R.string.task_field_due,
                    R.string.task_field_parent
                }) {
            assertNotNull(host.getString(field), offered(field));
        }
        offered(R.string.task_field_notes).performClick();
        idle();
        confirm("Before noon");
        assertTrue(shows(host.findViewById(R.id.task_page), "Before noon"));
    }

    @Test
    public void aShortcutAsksBeforeDroppingATasksChanges() throws Exception {
        openTask();
        type(R.id.task_page, R.string.event_field_summary, "Call Ann today");
        host.onNewIntent(new android.content.Intent(MainActivity.ACTION_NEXT));

        assertAsked(Panels.TASK);
        answer(AlertDialog.BUTTON_POSITIVE);
        assertEquals(Panels.TASKS, host.screen);
    }

    @Test
    public void anEntryTakesAnAlarmAndALinkFromAddField() throws Exception {
        openEntry(true);
        assertEquals(List.of("Delete", "Add field"), bar(R.id.event_actions));
        assertFalse(save(R.id.event_save).isEnabled());

        press(R.id.event_actions, "Add field");
        assertNotNull(offered(R.string.linked_link_to));
        offered(R.string.event_field_alarm).performClick();
        idle();
        answer(AlertDialog.BUTTON_POSITIVE);

        assertTrue(save(R.id.event_save).isEnabled());
        host.onBackPressed();
        assertAsked(Panels.EVENT_VIEW);
    }

    @Test
    public void anEntryOnAReadOnlyCalendarOnlyTakesLinks() throws Exception {
        openEntry(false);

        assertEquals(View.GONE, save(R.id.event_save).getVisibility());
        assertEquals(List.of("Add field"), bar(R.id.event_actions));
        press(R.id.event_actions, "Add field");
        ShadowAlertDialog.getLatestAlertDialog().dismiss();
        ShadowAlertDialog.reset();
        host.onBackPressed();
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        assertEquals(Panels.CALENDAR, host.screen);
    }

    @Test
    public void aContactIsEditedLinkedAndDeletedFromItsPage() throws Exception {
        openContact();
        assertEquals(List.of("Delete", "Add field"), bar(R.id.contact_actions));
        assertFalse(save(R.id.contact_save).isEnabled());
        press(R.id.contact_actions, "Add field");
        assertNotNull(offered(R.string.item_phone));
        assertNotNull(offered(R.string.linked_link_to));
        ShadowAlertDialog.getLatestAlertDialog().dismiss();

        type(R.id.contact_form, R.string.hint_display_name, "Jane D.");
        assertTrue(save(R.id.contact_save).isEnabled());
        host.onBackPressed();
        assertAsked(Panels.CONTACT);
        answer(AlertDialog.BUTTON_NEGATIVE);
        type(R.id.contact_form, R.string.hint_display_name, "Jane");
        assertFalse(save(R.id.contact_save).isEnabled());

        press(R.id.contact_actions, "Delete");
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertEquals(Panels.CONTACTS, host.screen);
        assertEquals(0, host.contacts.list(BOOK).size());
    }

    @Test
    public void everyPageStartsWithItsCollectionThenItsName() throws Exception {
        openEntry(true);
        assertStarts(R.id.event_view_page, "Home", EMAIL, "Title", "Lunch");
        openTask();
        assertStarts(R.id.task_page, "Home", EMAIL, "Title", "Call Ann");
        openContact();
        assertStarts(R.id.contact_form, "Contacts", EMAIL, "Display name", "Jane");
    }

    @Test
    public void aNewTaskAsksItsCalendarThenSwitchesItOnThePage() throws Exception {
        calendars();
        host.show(Panels.TASKS);
        settle();
        host.findViewById(R.id.bar_add).performClick();
        settle();
        assertEquals("asked over the list", Panels.TASKS, host.screen);
        assertPicker(EMAIL, "Home", "Work");

        pick(1);
        assertEquals(Panels.TASK, host.screen);
        assertStarts(R.id.task_page, "Work", EMAIL);
        row(R.id.task_page, "Work").performClick();
        idle();
        pick(0);
        assertStarts(R.id.task_page, "Home", EMAIL);
    }

    @Test
    public void aCaptureAsksNothing() throws Exception {
        calendars();
        host.onNewIntent(new android.content.Intent(MainActivity.ACTION_CAPTURE));
        settle();

        assertNull(ShadowAlertDialog.getLatestAlertDialog());
        assertEquals(Panels.TASK, host.screen);
        assertStarts(R.id.task_page, "Home", EMAIL);
    }

    @Test
    public void aNewEventAsksItsCalendarThenSwitchesItOnThePage() throws Exception {
        calendars();
        host.show(Panels.CALENDAR);
        settle();
        host.findViewById(R.id.bar_add).performClick();
        settle();
        assertEquals("asked over the list", Panels.CALENDAR, host.screen);
        assertPicker(EMAIL, "Home", "Work");

        pick(1);
        settle();
        assertEquals(Panels.EVENT_VIEW, host.screen);
        assertStarts(R.id.event_view_page, "Work", EMAIL);
        row(R.id.event_view_page, "Work").performClick();
        idle();
        pick(0);
        assertStarts(R.id.event_view_page, "Home", EMAIL);
    }

    /** Two CalDAV calendars taking entries and tasks, stored. */
    private void calendars() {
        events.replaceCalendars(
                EMAIL,
                List.of(
                        new Calendar("cal", "Home", DAV, "", null, "", true, true),
                        new Calendar("work", "Work", DAV + "work/", "", null, "", true, true)));
    }

    private static ViewGroup choices() {
        return ShadowAlertDialog.getLatestAlertDialog().findViewById(R.id.picker_rows);
    }

    private static void assertPicker(String... choices) {
        List<String> shown = new ArrayList<>();
        texts(choices(), shown);
        assertEquals(List.of(choices), shown);
    }

    private void pick(int index) {
        // NOTE: one account, open, its collections under its row.
        ((ViewGroup) choices().getChildAt(1)).getChildAt(index).performClick();
        idle();
    }

    /** The row of a page reading {@code text}: what answers a tap on it. */
    private View row(int page, String text) {
        View view = find(host.findViewById(page), text);
        while (!view.hasOnClickListeners()) {
            view = (View) view.getParent();
        }
        return view;
    }

    private static View find(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) {
            return view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = find(group.getChildAt(index), text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    /** The first texts of a page: where the item is kept, then its name. */
    private void assertStarts(int page, String... texts) {
        List<String> shown = new ArrayList<>();
        texts(host.findViewById(page), shown);
        assertEquals(List.of(texts), shown.subList(0, texts.length));
    }

    private static void texts(View view, List<String> into) {
        if (view.getVisibility() != View.VISIBLE) {
            return;
        }
        if (view instanceof TextView) {
            into.add(((TextView) view).getText().toString());
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                texts(group.getChildAt(index), into);
            }
        }
    }

    @Test
    public void aPageOpensAndLeavesAtOnce() throws Exception {
        task();
        host.show(Panels.TASKS);
        View page = (View) host.findViewById(R.id.task_actions).getParent();
        View content = (View) host.findViewById(R.id.task_page).getParent();

        host.taskPage.open(new TaskStore(parts).load(context).get(0));
        assertEquals(View.VISIBLE, page.getVisibility());
        assertNull(page.getAnimation());
        assertNull(content.getAnimation());

        host.show(Panels.TASKS);
        assertEquals(View.GONE, page.getVisibility());
        assertNull(page.getAnimation());
        assertNull(content.getAnimation());
    }

    @Test
    public void theCalendarsButtonShowsTheOtherView() throws Exception {
        calendar();
        host.show(Panels.CALENDAR);
        host.calendarList.reload();
        settle();
        ImageButton mode = host.findViewById(R.id.calendar_mode);
        assertEquals(View.VISIBLE, mode.getVisibility());
        String first = mode.getContentDescription().toString();

        mode.performClick();
        settle();
        String second = mode.getContentDescription().toString();
        mode.performClick();
        settle();

        assertEquals(
                List.of(
                                host.getString(R.string.calendar_mode_list),
                                host.getString(R.string.calendar_mode_week))
                        .stream().sorted().toList(),
                List.of(first, second).stream().sorted().toList());
        assertEquals("each tap goes to the other", first, mode.getContentDescription());
    }

    @Test
    public void aSelectionsBarStartsWithMoreOrDelete() throws Exception {
        task();
        host.show(Panels.TASKS);
        host.tasksList.show(Task.NEXT);
        settle();
        host.tasksList.toggleSelectAll();
        assertSelection("More", "Delete", "Category", "Due", "Status");

        host.tasksList.exitSelection();
        assertEquals(View.GONE, host.findViewById(R.id.selection_actions).getVisibility());
        openContact();
        host.show(Panels.CONTACTS);
        selectContacts();
        assertSelection("Delete");
    }

    private void assertSelection(String... actions) {
        assertEquals(View.VISIBLE, host.findViewById(R.id.selection_actions).getVisibility());
        assertEquals(List.of(actions), bar(R.id.selection_actions));
        assertTrue(
                "every row picked ticks the box",
                ((android.widget.CheckBox) host.findViewById(R.id.selection_all)).isChecked());
    }

    /** Selects the contacts under J, as a tap on the letter does. */
    private void selectContacts() throws Exception {
        java.lang.reflect.Method letter =
                org.pimalaya.contact.ContactsList.class.getDeclaredMethod(
                        "toggleLetter", String.class);
        letter.setAccessible(true);
        letter.invoke(contacts(), "J");
    }

    /** One CalDAV calendar taking entries and tasks, stored. */
    private EventStore.StoredCalendar calendar() {
        events.replaceCalendars(
                EMAIL, List.of(new Calendar("cal", "Home", DAV, "", null, "", true, true)));
        return events.loadCalendars().get(0);
    }

    private void task() throws Exception {
        new TaskWrites(parts).add(calendar(), "Call Ann", null, null, Task.NEXT, List.of());
    }

    private void openTask() throws Exception {
        if (new TaskStore(parts).load(context).isEmpty()) {
            task();
        }
        host.taskPage.open(new TaskStore(parts).load(context).get(0));
        settle();
    }

    private void openEntry(boolean writable) throws Exception {
        // NOTE: only a calendar the app shows without owning is read-only.
        String url = writable ? DAV : "local://phone/1";
        events.replaceCalendars(
                EMAIL, List.of(new Calendar("cal", "Home", url, "", null, "", writable, true)));
        EventStore.StoredCalendar home = events.loadCalendars().get(0);
        new CalendarStager(pimdir, clients)
                .mutateAdd(
                        home.id,
                        "lunch.ics",
                        "BEGIN:VCALENDAR\r\nVERSION:2.0\r\nPRODID:-//test//EN\r\n"
                                + "BEGIN:VEVENT\r\n"
                                + "UID:lunch\r\nDTSTAMP:20261101T090000Z\r\n"
                                + "DTSTART:20261120T120000Z\r\nDTEND:20261120T130000Z\r\n"
                                + "SUMMARY:Lunch\r\nEND:VEVENT\r\nEND:VCALENDAR\r\n",
                        Flags.none(),
                        null,
                        "");
        host.eventView.open(null, events.loadEvents().get(0), events.loadCalendars().get(0));
        settle();
    }

    private void openContact() throws Exception {
        List<Addressbook> books = List.of(new Addressbook("book", "Contacts", BOOK, null, null));
        host.base.replaceAddressbooks(EMAIL, books);
        new PimdirCollections(pimdir, context)
                .replace(EMAIL, PimdirSummary.CONTACT, PimdirCollections.of(EMAIL, books));
        host.contacts.save(
                BOOK,
                new Card(
                        "jane",
                        null,
                        null,
                        "BEGIN:VCARD\r\nVERSION:4.0\r\nUID:jane\r\nFN:Jane\r\n"
                                + "EMAIL:jane@example.org\r\nEND:VCARD\r\n"));
        host.show(Panels.CONTACTS);
        contacts().reload();
        settle();
        assertTrue(host.openContact("jane"));
        settle();
    }

    private org.pimalaya.contact.ContactsList contacts() throws Exception {
        Field field = MainActivity.class.getDeclaredField("contactsList");
        field.setAccessible(true);
        return (org.pimalaya.contact.ContactsList) field.get(host);
    }

    private void assertAsked(int panel) {
        AlertDialog asked = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("leaving asks", asked);
        assertTrue(asked.isShowing());
        assertEquals("Discard your changes?", shadowOf(asked).getMessage().toString());
        assertEquals("the page stays meanwhile", panel, host.screen);
    }

    private void answer(int button) {
        ShadowAlertDialog.getLatestAlertDialog().getButton(button).performClick();
        idle();
    }

    /** What a bar offers, in order. */
    private List<String> bar(int id) {
        List<String> names = new ArrayList<>();
        ViewGroup bar = host.findViewById(id);
        for (int index = 0; index < bar.getChildCount(); index++) {
            names.add(bar.getChildAt(index).getContentDescription().toString());
        }
        return names;
    }

    private View action(int id, String name) {
        ViewGroup bar = host.findViewById(id);
        return bar.getChildAt(bar(id).indexOf(name));
    }

    /** A page's save, last in its top bar, which names nothing else. */
    private TextView save(int id) {
        TextView save = host.findViewById(id);
        ViewGroup bar = (ViewGroup) save.getParent();
        assertEquals("last", bar.getChildCount() - 1, bar.indexOfChild(save));
        TextView title = bar.findViewById(R.id.page_title);
        assertEquals("", title.getText().toString());
        return save;
    }

    private void press(int id, String name) {
        action(id, name).performClick();
        idle();
    }

    /** The row of the open chooser offering {@code label}; null for none. */
    private View offered(int label) {
        return rowOf(
                ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView(),
                host.getString(label),
                1);
    }

    private void type(int page, int label, String value) {
        View row = rowOf(host.findViewById(page), host.getString(label), 2);
        assertNotNull("a row titled " + host.getString(label), row);
        row.performClick();
        confirm(value);
    }

    private void confirm(String value) {
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        first(dialog.getWindow().getDecorView()).setText(value);
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick();
        idle();
    }

    /** The clickable row {@code up} levels over a text; null when none. */
    private static View rowOf(View view, String title, int up) {
        if (view instanceof TextView && title.contentEquals(((TextView) view).getText())) {
            View row = view;
            for (int level = 0; level < up; level++) {
                row = (View) row.getParent();
            }
            return row.hasOnClickListeners() ? row : null;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = rowOf(group.getChildAt(index), title, up);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static EditText first(View view) {
        if (view instanceof EditText) {
            return (EditText) view;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                EditText found = first(group.getChildAt(index));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static boolean shows(View view, String text) {
        if (view instanceof TextView && text.contentEquals(((TextView) view).getText())) {
            return true;
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                if (shows(group.getChildAt(index), text)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** The thread a list reads its rows on. */
    private static ExecutorService reads(Class<?> list, Object of) throws Exception {
        Field field = list.getDeclaredField("reads");
        field.setAccessible(true);
        return (ExecutorService) field.get(of);
    }

    /** Lets the reads, the writes and what they post run out. */
    private void settle() throws Exception {
        ExecutorService tasks = reads(TasksList.class, host.tasksList);
        ExecutorService agenda = reads(CalendarList.class, host.calendarList);
        for (int round = 0; round < 4; round++) {
            tasks.submit(() -> {}).get(10, TimeUnit.SECONDS);
            agenda.submit(() -> {}).get(10, TimeUnit.SECONDS);
            host.io.submit(() -> {}).get(10, TimeUnit.SECONDS);
            idle();
        }
    }
}
