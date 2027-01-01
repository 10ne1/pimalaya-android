package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.AlertDialog;
import android.app.Application;
import android.content.ContentValues;
import android.net.ConnectivityManager;
import android.os.Looper;
import android.provider.CalendarContract;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.ListView;
import android.widget.RadioButton;
import android.widget.Switch;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.CalendarList;
import org.pimalaya.calendar.CalendarRows;
import org.pimalaya.calendar.CalendarStager;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.calendar.FakeCalendarProvider;
import org.pimalaya.calendar.PhoneCalendars;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.Calendar;
import org.pimalaya.client.CalendarPerson;
import org.pimalaya.client.CalendarRole;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.Flags;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.pimdir.DefaultCollection;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.setup.AccountSettings;
import org.pimalaya.setup.CalendarPage;
import org.pimalaya.task.TasksList;
import org.pimalaya.ui.Panels;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ActivityController;
import org.robolectric.shadows.ShadowAlertDialog;
import org.robolectric.shadows.ShadowToast;

/**
 * An account's calendars managed in the app itself: their rows in its
 * settings, their page, and what each change leaves on the phone.
 */
@RunWith(RobolectricTestRunner.class)
public class CalendarPageTest {
    private static final String EMAIL = ManagedGoogle.EMAIL;
    private static final String DAV_EMAIL = "jane@example.org";
    private static final String DAV = "https://dav.example.org/";
    private static final String PRIMARY = EMAIL;
    private static final String FAMILY = "family";
    private static final String CLUB = "club";
    private static final String HOLIDAYS = "holidays";
    private static final String LEA = "lea@example.net";
    private static final String BRUNO = "bruno@example.com";

    private Application context;
    private ManagedGoogle google;
    private MainActivity host;
    private PimdirDb pimdir;
    private EventStore events;

    @Before
    public void setUp() throws Exception {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        SecureStore store = new SecureStore(context);
        store.connect(
                EMAIL,
                PimDomain.CALENDAR,
                ManagedGoogle.BASE,
                null,
                AccountCredential.password(EMAIL, "secret"));
        store.connect(
                DAV_EMAIL,
                PimDomain.CALENDAR,
                DAV,
                null,
                AccountCredential.password(DAV_EMAIL, "secret"));

        google = new ManagedGoogle();
        google.add(PRIMARY, "Alex", "#9fe1e7", true, ManagedGoogle.owned(true));
        google.add(FAMILY, "Family", "#7bd148", true, ManagedGoogle.owned(false));
        google.add(CLUB, "Climbing club", "#fa573c", true, ManagedGoogle.sharedBy(BRUNO, "writer"));
        google.add(
                HOLIDAYS,
                "Public holidays",
                "#b99aff",
                false,
                ManagedGoogle.sharedBy(null, "reader"));
        google.add("tasks/list-1", "My Tasks", null, true, null);
        google.grant(ManagedGoogle.url(FAMILY), LEA, CalendarRole.WRITE);
        google.grant(ManagedGoogle.url(FAMILY), BRUNO, CalendarRole.READ);

        google.others =
                List.of(new Calendar("work", "Work", DAV + "work/", null, null, "", true));

        // NOTE: the activity's bridge client swapped before it is created, so
        // its own page and passes reach the simulated server.
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        Field clients = MainActivity.class.getDeclaredField("clients");
        clients.setAccessible(true);
        clients.set(
                controller.get(),
                new Clients(
                        new AccountClient(), new ContactClient(), google, new MailClient(),
                        new OfflineClient()));
        host = controller.create().get();
        pimdir = App.of(context).pimdir();
        events = new EventStore(context, pimdir);
        events.replaceCalendars(EMAIL, List.copyOf(google.calendars.values()));
        events.replaceCalendars(DAV_EMAIL, google.others);
        settle();
        ShadowAlertDialog.reset();
    }

    @Test
    public void theSettingsListEachCalendarOverWhatSetsItApart() throws Exception {
        ListView settings = openSettings(EMAIL);

        assertRow(settings, "Alex", "Default");
        assertRow(settings, "Family", "Shared · 2 people");
        assertRow(settings, "Climbing club", "Shared by " + BRUNO);
        assertRow(settings, "Public holidays", "Read only");
        assertRow(settings, "My Tasks", "Tasks");
        assertFalse(shows(settings, host.getString(R.string.subscribed_calendars)));
        assertNotNull("the row adding one", described(settings, "New calendar"));
    }

    @Test
    public void anotherBackendKeepsItsSubscribedRowAndOpensNoPage() throws Exception {
        ListView settings = openSettings(DAV_EMAIL);

        assertTrue(shows(settings, host.getString(R.string.subscribed_calendars)));
        assertFalse(shows(settings, "Work"));
        assertNull(described(settings, "New calendar"));
    }

    @Test
    public void aNameOpensItsPageAndATaskListOpensNone() throws Exception {
        ListView settings = openSettings(EMAIL);
        assertFalse(opener(settings, "My Tasks").hasOnClickListeners());

        opener(settings, "Family").performClick();
        settle();
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(shows(page(), "Family"));

        host.onBackPressed();
        assertEquals("back on the settings", Panels.ACCOUNT, host.screen);
        assertNull(ShadowAlertDialog.getLatestAlertDialog());
    }

    @Test
    public void aSwitchShowsACalendarAsTheFilterDoes() throws Exception {
        MergedFilter filter = MergedFilter.of(context, PimDomain.CALENDAR);
        toggle(openSettings(EMAIL), "Family").setChecked(false);
        settle();
        assertFalse(filter.ticked(EMAIL, id(FAMILY)));
        assertTrue(filter.ticked(EMAIL, id(CLUB)));

        filter.toggleAccount(EMAIL);
        assertFalse(filter.ticked(EMAIL, id(CLUB)));
        toggle(openSettings(EMAIL), "Family").setChecked(true);
        settle();
        assertTrue("on, its account shown for it", filter.ticked(EMAIL, id(FAMILY)));
        assertFalse("and it alone", filter.ticked(EMAIL, id(CLUB)));
    }

    @Test
    public void theUsersOwnCalendarIsDeletedAndShared() throws Exception {
        open(FAMILY);

        assertEquals(
                List.of(
                        "Name", "Family", "Color", "Olive", LEA, "Edits events", BRUNO,
                        "Sees events"),
                texts(page()));
        assertEquals(List.of("Delete", "Share with a person"), bar());
        assertFalse(save().isEnabled());
    }

    @Test
    public void thePrimaryCalendarIsNeverDeleted() throws Exception {
        open(PRIMARY);

        assertEquals(List.of("Share with a person"), bar());
    }

    @Test
    public void someoneElsesCalendarOnlyLeavesTheList() throws Exception {
        open(CLUB);
        assertEquals(List.of("Remove from list"), bar());
        assertTrue(
                shows(
                        page(),
                        "Shared by " + BRUNO + ". This name and color are yours alone."));

        press("Remove from list");
        assertEquals("nothing before the answer", List.of(), google.asked);
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();

        assertEquals(List.of("unlist " + CLUB), google.asked);
        assertFalse(roster().contains("Climbing club"));
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aReadOnlyCalendarIsNeitherSharedNorDeleted() throws Exception {
        open(HOLIDAYS);

        assertEquals(List.of("Remove from list"), bar());
        assertTrue(shows(page(), "This name and color are yours alone."));
        assertFalse(shows(page(), LEA));
    }

    @Test
    public void aSaveSendsEachChangeAndEveryListFollows() throws Exception {
        open(FAMILY);
        rename("Home");
        pickHue("Violet");
        share("ana@example.net", "Edit events");
        assertEquals("nothing before Save", List.of(), google.asked);
        save().performClick();
        settle();

        assertEquals(
                List.of(
                        "rename family Home",
                        "recolor family #A670CC",
                        "share family ana@example.net writer"),
                google.asked);
        assertTrue(roster().contains("Home"));
        assertFalse(roster().contains("Family"));
        assertEquals(Panels.ACCOUNT, host.screen);
        ListView settings = host.findViewById(R.id.account_list);
        layout(settings);
        assertRow(settings, "Home", "Shared · 3 people");
    }

    @Test
    public void aRenameLeavesTheColorOfTheServer() throws Exception {
        open(FAMILY);
        rename("Home");
        pickHue("Olive");
        save().performClick();
        settle();

        assertEquals(List.of("rename family Home"), google.asked);
        assertEquals("#7bd148", google.calendars.get(ManagedGoogle.url(FAMILY)).color());
    }

    @Test
    public void aPersonsRoleIsChangedAndTheirAccessTakenAway() throws Exception {
        google.people
                .get(ManagedGoogle.url(FAMILY))
                .add(
                        new CalendarPerson(
                                "group:team@example.com", "team@example.com", "reader", true));
        open(FAMILY);
        assertFalse(
                "a group is left as it is",
                rowOf("team@example.com").hasOnClickListeners());

        rowOf(LEA).performClick();
        idle();
        radio("See events").performClick();
        answer(AlertDialog.BUTTON_POSITIVE);
        rowOf(BRUNO).performClick();
        idle();
        answer(AlertDialog.BUTTON_NEUTRAL);
        assertFalse(shows(page(), BRUNO));
        save().performClick();
        settle();

        assertEquals(
                List.of("role family user:" + LEA + " reader", "unshare family user:" + BRUNO),
                google.asked);
    }

    @Test
    public void aChangeTakenBackLeavesNothingToSave() throws Exception {
        open(FAMILY);
        rename("Home");
        assertTrue(save().isEnabled());
        rename("Family");
        share("ana@example.net", "See events");
        rowOf("ana@example.net").performClick();
        idle();
        answer(AlertDialog.BUTTON_NEUTRAL);

        assertFalse(save().isEnabled());
    }

    @Test
    public void leavingWithChangesAsksFirst() throws Exception {
        open(FAMILY);
        rename("Home");
        host.onBackPressed();
        assertEquals("Discard your changes?", said());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);

        answer(AlertDialog.BUTTON_POSITIVE);
        assertEquals(Panels.ACCOUNT, host.screen);
        assertEquals(List.of(), google.asked);
    }

    @Test
    public void offlineNothingIsSentAndThePageKeepsWhatWasTyped() throws Exception {
        open(FAMILY);
        rename("Home");
        offline();
        save().performClick();
        settle();

        assertEquals("This needs a connection. Nothing was sent.", said());
        assertEquals(List.of(), google.asked);
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(shows(page(), "Home"));
        assertTrue(save().isEnabled());
        assertTrue(roster().contains("Family"));

        press("Delete");
        settle();
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertEquals("This needs a connection. Nothing was sent.", said());
        assertEquals(List.of(), google.asked);
    }

    @Test
    public void aRefusalIsSaidOnThePageWhichKeepsWhatWasTyped() throws Exception {
        google.refused = "rename";
        open(FAMILY);
        rename("Home");
        save().performClick();
        settle();

        assertEquals("Google says no", said());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(shows(page(), "Home"));
        assertTrue(save().isEnabled());
        assertTrue(roster().contains("Family"));
    }

    @Test
    public void aSaveStoppedHalfwaySaysWhatWasDoneAndSendsTheRestAlone() throws Exception {
        google.refused = "recolor";
        open(FAMILY);
        rename("Home");
        pickHue("Pink");
        share("ana@example.net", "See events");
        save().performClick();
        settle();

        assertEquals("Saved: its name.\n\nThe rest was not: Google says no", said());
        assertEquals("the refusal stops the rest", 2, google.asked.size());
        assertTrue(roster().contains("Home"));
        assertTrue(shows(page(), "Home"));
        assertTrue(shows(page(), "Pink"));
        assertTrue(shows(page(), "ana@example.net"));

        google.refused = null;
        google.asked.clear();
        save().performClick();
        settle();
        assertEquals(
                List.of("recolor family #E0709F", "share family ana@example.net reader"),
                google.asked);
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aNewCalendarIsOnEverywhere() throws Exception {
        PhoneCalendars.setAccount(context, EMAIL, true);
        mirror();
        MergedFilter.of(context, PimDomain.CALENDAR).toggleAccount(EMAIL);
        ListView settings = openSettings(EMAIL);
        described(settings, "New calendar").performClick();
        settle();
        assertEquals(List.of("Name", "Not set", "Color", "Blue"), texts(page()));
        assertEquals(List.of(), bar());
        assertFalse(save().isEnabled());

        rename("Books");
        save().performClick();
        settle();

        assertEquals(List.of("create Books", "recolor new6 #5E75D1"), google.asked);
        assertTrue(roster().contains("Books"));
        assertTrue(
                MergedFilter.of(context, PimDomain.CALENDAR).ticked(EMAIL, id("new6")));
        assertTrue("on the phone too", CalendarRows.shown(context).contains(id("new6")));
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aCreateWhoseAnswerWasLostMakesOneCalendar() throws Exception {
        google.lost = "create";
        open(null);
        rename("Books");
        google.cut = true;
        save().performClick();
        settle();
        assertEquals(
                "No answer came, so it may have gone through. The next try looks first.", said());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);

        save().performClick();
        settle();
        assertEquals("still unlisted, nothing sent again", List.of("create Books"), google.asked);

        google.unlistable = false;
        rename("My books");
        save().performClick();
        settle();
        assertEquals(
                List.of("create Books", "rename new6 My books", "recolor new6 #5E75D1"),
                google.asked);
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aChangeWhoseAnswerWasLostIsReadOffTheListing() throws Exception {
        google.lost = "rename";
        open(FAMILY);
        rename("Home");
        save().performClick();
        settle();

        assertEquals(List.of("rename family Home"), google.asked);
        assertTrue(roster().contains("Home"));
        assertEquals("it landed, so the page is done", Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aCalendarGoneFromTheServerClosesItsPage() throws Exception {
        open(FAMILY);
        google.calendars.remove(ManagedGoogle.url(FAMILY));
        google.refused = "rename";
        rename("Home");
        save().performClick();
        settle();

        assertEquals(
                "This calendar is no longer on the server", ShadowToast.getTextOfLatestToast());
        assertEquals(Panels.ACCOUNT, host.screen);
        assertFalse(roster().contains("Family"));
    }

    @Test
    public void aDeletionSaysWhatGoesThenLeavesThePhoneWhole() throws Exception {
        google.event(FAMILY, "one");
        google.event(FAMILY, "two");
        host.sync.syncCalendars();
        settle();
        PhoneCalendars.setAccount(context, EMAIL, true);
        mirror();
        DefaultCollection.choose(context, EMAIL, PimdirSummary.CALENDAR, id(FAMILY));
        assertTrue(CalendarRows.shown(context).contains(id(FAMILY)));

        open(FAMILY);
        press("Delete");
        settle();
        assertEquals("Delete Family?", title());
        assertEquals(
                "Its 2 events are deleted for good, for you and for the 2 people it is shared"
                        + " with.",
                said());
        answer(AlertDialog.BUTTON_NEGATIVE);
        settle();
        assertEquals("nothing before the answer", List.of(), google.asked);

        press("Delete");
        settle();
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertEquals(List.of("delete family"), google.asked);
        assertFalse(roster().contains("Family"));
        assertEquals(0, events.loadEvents().size());
        assertFalse("off the phone too", CalendarRows.shown(context).contains(id(FAMILY)));
        assertEquals(
                "the default is the account's again",
                id(PRIMARY),
                DefaultCollection.of(
                                context,
                                EMAIL,
                                PimdirSummary.CALENDAR,
                                host.sync.passes().collectionsOf(PimDomain.CALENDAR))
                        .id);
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aCalendarTurnedOffCountsItsEventsAsAtLeast() throws Exception {
        google.event(FAMILY, "one");
        google.event(FAMILY, "two");
        host.sync.syncCalendars();
        settle();
        MergedFilter.of(context, PimDomain.CALENDAR).toggleCollection(id(FAMILY));

        open(FAMILY);
        press("Delete");
        settle();
        assertEquals(
                "At least 2 events are deleted for good, for you and for the 2 people it is"
                        + " shared with.",
                said());
    }

    @Test
    public void changesNotSentGoWithACalendarDeletedAndItSaysSo() throws Exception {
        host.sync.syncCalendars();
        settle();
        owe(FAMILY);
        open(FAMILY);
        press("Delete");
        settle();
        assertEquals(
                "Its 1 event is deleted for good, for you and for the 2 people it is shared"
                        + " with.\n\n1 change not sent yet goes too.",
                said());

        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertFalse(roster().contains("Family"));
        assertEquals(0, events.loadEvents().size());
    }

    @Test
    public void aCalendarOwingChangesStaysOnTheListUntilTheyAreSent() throws Exception {
        host.sync.syncCalendars();
        settle();
        owe(CLUB);
        open(CLUB);
        press("Remove from list");
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();

        assertEquals(
                "Some changes to this calendar are not sent yet. Sync first, then remove it from"
                        + " the list.",
                said());
        assertEquals(List.of(), google.asked);
        assertEquals(1, events.loadEvents().size());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
    }

    @Test
    public void anEditOfThePhonesCalendarAppIsOwedToo() throws Exception {
        google.event(CLUB, "one");
        host.sync.syncCalendars();
        settle();
        PhoneCalendars.setAccount(context, EMAIL, true);
        mirror();
        ContentValues edit = new ContentValues();
        edit.put(CalendarContract.Events.TITLE, "Moved by hand");
        assertEquals(
                1,
                context.getContentResolver()
                        .update(CalendarContract.Events.CONTENT_URI, edit, null, null));

        open(CLUB);
        press("Remove from list");
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();

        assertEquals(
                "Some changes to this calendar are not sent yet. Sync first, then remove it from"
                        + " the list.",
                said());
        assertEquals(List.of(), google.asked);
        assertTrue(roster().contains("Climbing club"));
    }

    @Test
    public void nothingIsDeletedWhileASyncRuns() throws Exception {
        open(FAMILY);
        assertTrue(pimdir.locks().takeSync());
        try {
            press("Delete");
            settle();
            answer(AlertDialog.BUTTON_POSITIVE);
            settle();
        } finally {
            pimdir.locks().releaseSync();
        }

        assertEquals(List.of(), google.asked);
        assertEquals("Wait for the sync to finish", ShadowToast.getTextOfLatestToast());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(roster().contains("Family"));
    }

    @Test
    public void aListingReadBeforeACreateDoesNotUndoIt() throws Exception {
        open(null);
        rename("Books");
        CountDownLatch answer = new CountDownLatch(1);
        google.read = new CountDownLatch(1);
        google.answer = answer;
        host.sync.syncCalendars();
        assertTrue(google.read.await(10, TimeUnit.SECONDS));

        save().performClick();
        // NOTE: time for the save to go past the pass's listing, were nothing
        // to hold it back.
        Thread.sleep(400);
        answer.countDown();
        settle();

        assertTrue(roster().contains("Books"));
    }

    private static String id(String calendar) {
        return PimdirAccount.collectionId(
                new PimdirAccount(RuntimeEnvironment.getApplication()).idOf(EMAIL),
                ManagedGoogle.url(calendar));
    }

    /** The names of the account's calendars, as every list reads them. */
    private List<String> roster() {
        List<String> names = new ArrayList<>();
        for (EventStore.StoredCalendar calendar : events.loadCalendars()) {
            if (calendar.accountEmail.equals(EMAIL)) {
                names.add(calendar.name);
            }
        }
        return names;
    }

    /** Puts the account's calendars in the phone's own. */
    private void mirror() throws Exception {
        shadowOf(context)
                .grantPermissions(
                        Manifest.permission.READ_CALENDAR, Manifest.permission.WRITE_CALENDAR);
        Robolectric.setupContentProvider(FakeCalendarProvider.class, CalendarContract.AUTHORITY);
        CalendarRows.reconcile(context, pimdir);
    }

    /** Adds an event the calendar's server has not got. */
    private void owe(String calendar) throws Exception {
        google.event("unsent", "lunch");
        new CalendarStager(pimdir, Clients.real())
                .mutateAdd(
                        id(calendar),
                        "lunch.ics",
                        google.events.get(ManagedGoogle.url("unsent")).get("lunch"),
                        Flags.none(),
                        null,
                        "");
    }

    private void offline() {
        shadowOf(context.getSystemService(ConnectivityManager.class)).setActiveNetworkInfo(null);
    }

    private ListView openSettings(String email) throws Exception {
        ((AccountSettings) field(host, "accountSettings")).open(email);
        settle();
        ListView settings = host.findViewById(R.id.account_list);
        layout(settings);
        return settings;
    }

    private static void layout(ListView list) {
        list.measure(
                View.MeasureSpec.makeMeasureSpec(360, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(4000, View.MeasureSpec.EXACTLY));
        list.layout(0, 0, 360, 4000);
    }

    /** Opens a calendar's page from the settings, null for a new one. */
    private void open(String calendar) throws Exception {
        ((AccountSettings) field(host, "accountSettings")).open(EMAIL);
        ((CalendarPage) field(host, "calendarPage"))
                .open(EMAIL, calendar == null ? null : id(calendar));
        settle();
        ShadowAlertDialog.reset();
    }

    private static Object field(Object of, String name) throws Exception {
        Field field = of.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field.get(of);
    }

    private ViewGroup page() {
        return host.findViewById(R.id.calendar_page);
    }

    private TextView save() {
        return host.findViewById(R.id.calendar_page_save);
    }

    /** What the page's bar offers, as it is spoken. */
    private List<String> bar() {
        List<String> names = new ArrayList<>();
        ViewGroup bar = host.findViewById(R.id.calendar_page_actions);
        for (int index = 0; index < bar.getChildCount(); index++) {
            names.add(bar.getChildAt(index).getContentDescription().toString());
        }
        return names;
    }

    private void press(String action) {
        ViewGroup bar = host.findViewById(R.id.calendar_page_actions);
        bar.getChildAt(bar().indexOf(action)).performClick();
        idle();
    }

    private void rename(String name) {
        rowOf("Name").performClick();
        idle();
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        first(dialog.getWindow().getDecorView()).setText(name);
        answer(AlertDialog.BUTTON_POSITIVE);
    }

    private void pickHue(String hue) {
        rowOf("Color").performClick();
        idle();
        ViewGroup rows = ShadowAlertDialog.getLatestAlertDialog().findViewById(R.id.picker_rows);
        assertEquals(8, rows.getChildCount());
        find(rows, hue).performClick();
        idle();
    }

    private void share(String address, String role) {
        press("Share with a person");
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        EditText typed = first(dialog.getWindow().getDecorView());
        assertFalse(dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        typed.setText(EMAIL);
        assertFalse(
                "not with oneself", dialog.getButton(AlertDialog.BUTTON_POSITIVE).isEnabled());
        typed.setText(address);
        radio(role).performClick();
        answer(AlertDialog.BUTTON_POSITIVE);
    }

    private static RadioButton radio(String label) {
        return (RadioButton)
                find(
                        ShadowAlertDialog.getLatestAlertDialog().getWindow().getDecorView(),
                        label);
    }

    private void answer(int button) {
        ShadowAlertDialog.getLatestAlertDialog().getButton(button).performClick();
        idle();
    }

    /** What the dialog on screen says. */
    private static String said() {
        AlertDialog dialog = ShadowAlertDialog.getLatestAlertDialog();
        assertNotNull("a dialog", dialog);
        return shadowOf(dialog).getMessage().toString();
    }

    private static String title() {
        return shadowOf(ShadowAlertDialog.getLatestAlertDialog()).getTitle().toString();
    }

    /** The page's row titled {@code title}. */
    private View rowOf(String title) {
        View found = find(page(), title);
        assertNotNull("a row titled " + title, found);
        return (View) found.getParent().getParent();
    }

    /** The settings' row of a calendar. */
    private static View calendarRow(ListView settings, String name) {
        View found = find(settings, name);
        assertNotNull("a row named " + name, found);
        while (found.findViewById(R.id.account_calendar_switch) == null) {
            found = (View) found.getParent();
        }
        return found;
    }

    private static void assertRow(ListView settings, String name, String line) {
        TextView said = calendarRow(settings, name).findViewById(R.id.account_calendar_line);
        assertEquals(name, line, said.getText().toString());
    }

    private static View opener(ListView settings, String name) {
        return calendarRow(settings, name).findViewById(R.id.account_calendar_open);
    }

    private static Switch toggle(ListView settings, String name) {
        ViewGroup slot = calendarRow(settings, name).findViewById(R.id.account_calendar_switch);
        return (Switch) slot.getChildAt(0);
    }

    private static boolean shows(View view, String text) {
        return find(view, text) != null;
    }

    private static List<String> texts(View view) {
        List<String> texts = new ArrayList<>();
        if (view instanceof TextView text) {
            texts.add(text.getText().toString());
        }
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                texts.addAll(texts(group.getChildAt(index)));
            }
        }
        return texts;
    }

    private static View find(View view, String text) {
        if (view instanceof TextView named && text.contentEquals(named.getText())) {
            return view;
        }
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = find(group.getChildAt(index), text);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static View described(View view, String description) {
        if (view.getContentDescription() != null
                && description.contentEquals(view.getContentDescription())) {
            return view;
        }
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                View found = described(group.getChildAt(index), description);
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static EditText first(View view) {
        if (view instanceof EditText input) {
            return input;
        }
        if (view instanceof ViewGroup group) {
            for (int index = 0; index < group.getChildCount(); index++) {
                EditText found = first(group.getChildAt(index));
                if (found != null) {
                    return found;
                }
            }
        }
        return null;
    }

    private static void idle() {
        shadowOf(Looper.getMainLooper()).idle();
    }

    /** Lets the page, the passes, the lists and what they post run out. */
    private void settle() throws Exception {
        List<ExecutorService> executors =
                List.of(
                        host.interactive,
                        host.io,
                        (ExecutorService) reads(TasksList.class, host.tasksList),
                        (ExecutorService) reads(CalendarList.class, host.calendarList));
        for (int round = 0; round < 5; round++) {
            for (ExecutorService executor : executors) {
                executor.submit(() -> {}).get(10, TimeUnit.SECONDS);
            }
            idle();
        }
    }

    private static Object reads(Class<?> list, Object of) throws Exception {
        Field field = list.getDeclaredField("reads");
        field.setAccessible(true);
        return field.get(of);
    }
}
