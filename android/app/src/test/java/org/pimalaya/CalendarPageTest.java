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
import java.util.Map;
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
import org.pimalaya.client.CalendarPerson;
import org.pimalaya.client.CalendarRights;
import org.pimalaya.client.CalendarRole;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.Flags;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.filter.FilterPage;
import org.pimalaya.pimdir.DefaultCollection;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.setup.AccountSettings;
import org.pimalaya.setup.CalendarPage;
import org.pimalaya.task.TaskStore;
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
    private static final String EMAIL = ManagedCalendars.EMAIL;
    private static final String DAV_EMAIL = "jane@example.org";
    private static final String DAV = "https://dav.example.org/";
    private static final String WORK = DAV + "work/";
    private static final String GRAPH_EMAIL = "alex@outlook.com";
    private static final String GRAPH = AccountClient.msgraphBase(GRAPH_EMAIL);
    private static final String JMAP_EMAIL = "alex@fastmail.com";
    private static final String JMAP =
            AccountClient.jmapBase("https://jmap.example.org/session");
    private static final String PRIMARY = EMAIL;
    private static final String FAMILY = "family";
    private static final String CLUB = "club";
    private static final String HOLIDAYS = "holidays";
    private static final String LEA = "lea@example.net";
    private static final String BRUNO = "bruno@example.com";

    private Application context;
    private ManagedCalendars servers;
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
                ManagedCalendars.BASE,
                null,
                AccountCredential.password(EMAIL, "secret"));
        Map<String, String> others =
                Map.of(DAV_EMAIL, DAV, GRAPH_EMAIL, GRAPH, JMAP_EMAIL, JMAP);
        others.forEach(
                (email, base) ->
                        store.connect(
                                email,
                                PimDomain.CALENDAR,
                                base,
                                null,
                                AccountCredential.password(email, "secret")));

        servers = new ManagedCalendars();
        servers.add(PRIMARY, "Alex", "#9fe1e7", true, ManagedCalendars.owned(true));
        servers.add(FAMILY, "Family", "#7bd148", true, ManagedCalendars.owned(false));
        servers.add(CLUB, "Climbing club", "#fa573c", true, ManagedCalendars.sharedBy(BRUNO, "writer"));
        servers.add(
                HOLIDAYS,
                "Public holidays",
                "#b99aff",
                false,
                ManagedCalendars.sharedBy(null, "reader"));
        servers.add("tasks/list-1", "My Tasks", null, true, null);
        servers.grant(ManagedCalendars.url(FAMILY), LEA, CalendarRole.WRITE);
        servers.grant(ManagedCalendars.url(FAMILY), BRUNO, CalendarRole.READ);

        servers.add(WORK, "work", "Work", "#5e75d1", true, ManagedCalendars.unshared(false));
        servers.type(WORK, false);
        servers.add(
                DAV + "team/", "team", "Team", null, true,
                new CalendarRights(
                        "", false, false, null, false, false, false, false, false));
        servers.type(DAV + "team/", false);

        servers.add(
                GRAPH + "/main", "main", "Agenda", null, true, ManagedCalendars.unshared(true));
        servers.add(
                GRAPH + "/team", "team", "Team", "#5E75D1", true,
                ManagedCalendars.unshared(false));
        servers.add(
                GRAPH + "/bruno", "bruno", "Bruno", null, true,
                new CalendarRights(
                        "", false, false, BRUNO, true, false, false, false, false));
        servers.add(
                JMAP + "/u1/trips", "trips", "Trips", "#3C9E70", true,
                ManagedCalendars.unshared(false));
        servers.add(
                JMAP + "/u1/choir", "choir", "Choir", "#E0709F", false,
                ManagedCalendars.sharedBy(null, ""));

        // NOTE: the activity's bridge client swapped before it is created, so
        // its own page and passes reach the simulated server.
        ActivityController<MainActivity> controller = Robolectric.buildActivity(MainActivity.class);
        Field clients = MainActivity.class.getDeclaredField("clients");
        clients.setAccessible(true);
        clients.set(
                controller.get(),
                new Clients(
                        new AccountClient(), new ContactClient(), servers, new MailClient(),
                        new OfflineClient()));
        host = controller.create().get();
        pimdir = App.of(context).pimdir();
        events = new EventStore(context, pimdir);
        events.replaceCalendars(EMAIL, servers.of(ManagedCalendars.BASE));
        others.forEach((email, base) -> events.replaceCalendars(email, servers.of(base)));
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
    public void everyBackendListsItsCalendarsInPlaceOfTheSubscribedRow() throws Exception {
        ListView settings = openSettings(GRAPH_EMAIL);
        assertRow(settings, "Agenda", "Default");
        assertRow(settings, "Team", "");
        assertRow(settings, "Bruno", "Shared by " + BRUNO);
        assertFalse(shows(settings, host.getString(R.string.subscribed_calendars)));
        assertNotNull("the row adding one", described(settings, "New calendar"));

        settings = openSettings(JMAP_EMAIL);
        assertRow(settings, "Choir", "Read only");
        assertFalse(shows(settings, host.getString(R.string.subscribed_calendars)));
        assertNotNull("the row adding one", described(settings, "New calendar"));

        settings = openSettings(DAV_EMAIL);
        assertRow(settings, "Work", "");
        assertRow(settings, "Team", "Shared with you");
        assertFalse(shows(settings, host.getString(R.string.subscribed_calendars)));
        assertNotNull("the row adding one", described(settings, "New calendar"));
    }

    @Test
    public void aCalendarOnCaldavIsManagedWhenItIsTheUsers() throws Exception {
        open(DAV_EMAIL, WORK);
        assertEquals(
                "no people, and its type is set for good",
                List.of("Name", "Work", "Color", "Blue"),
                texts(page()));
        assertEquals(List.of("Delete"), bar());

        rename("Office");
        pickHue("Violet");
        save().performClick();
        settle();
        assertEquals(List.of("rename work Office", "recolor work #A670CC"), servers.asked);
        assertEquals(List.of("Office", "Team"), roster(DAV_EMAIL));
    }

    @Test
    public void someoneElsesCalendarOnCaldavIsLeftAsItIs() throws Exception {
        open(DAV_EMAIL, DAV + "team/");

        assertEquals(List.of(), bar());
        assertFalse(rowOf("Name").hasOnClickListeners());
        assertFalse(rowOf("Color").hasOnClickListeners());
        assertTrue("and the page says why", shows(page(), "Shared with you"));
    }

    @Test
    public void aTaskListIsCreatedOnCaldavAndHoldsNoEvent() throws Exception {
        ListView settings = openSettings(DAV_EMAIL);
        assertTrue(shows(settings, host.getString(R.string.account_tasks_none_caldav)));

        open(DAV_EMAIL, null);
        assertEquals(
                List.of("Name", "Not set", "Type", "Events", "Color", "Blue"), texts(page()));
        rename("Errands");
        pickType("Tasks");
        assertTrue(shows(page(), "Tasks"));
        save().performClick();
        settle();

        assertEquals(
                List.of("create Errands for tasks", "recolor new3 #5E75D1"), servers.asked);
        String list = id(DAV_EMAIL, DAV + "new3/");
        for (EventStore.StoredCalendar calendar : events.loadCalendars()) {
            if (calendar.accountEmail.equals(DAV_EMAIL)) {
                assertEquals(
                        calendar.name, calendar.id.equals(list), TaskStore.takesTasks(calendar));
            }
        }
        settings = openSettings(DAV_EMAIL);
        assertRow(settings, "Errands", "Tasks");
        assertTrue(shows(settings, host.getString(R.string.account_tasks_in, "Errands")));

        host.eventView.composeNew();
        idle();
        ViewGroup rows = ShadowAlertDialog.getLatestAlertDialog().findViewById(R.id.picker_rows);
        // NOTE: an account's collections stand just under its row.
        int account = rows.indexOfChild(choice(rows, DAV_EMAIL));
        assertEquals(List.of("Team", "Work"), texts(rows.getChildAt(account + 1)));

        PhoneCalendars.setAccount(context, DAV_EMAIL, true);
        mirror();
        assertTrue(CalendarRows.shown(context).contains(id(DAV_EMAIL, WORK)));
        assertFalse(CalendarRows.shown(context).contains(list));
    }

    @Test
    public void aTaskListIsNeverTheDefaultOfNewEvents() throws Exception {
        servers.calendars.remove(DAV + "team/");
        servers.add(
                DAV + "errands/", "errands", "Errands", null, true,
                ManagedCalendars.unshared(false));
        servers.type(DAV + "errands/", true);
        events.replaceCalendars(DAV_EMAIL, servers.of(DAV));

        ListView settings = openSettings(DAV_EMAIL);
        assertRow(settings, "Work", "Default");
        assertRow(settings, "Errands", "Tasks");

        ((FilterPage) field(host, "filterPage")).open(PimDomain.CALENDAR);
        idle();
        List<String> filter = texts(host.findViewById(R.id.filter_content));
        int work = filter.indexOf("Work");
        assertEquals(List.of("Work", "Default"), filter.subList(work, work + 2));
        assertFalse(
                "none to choose but Work",
                filter.contains(host.getString(R.string.filter_set_default)));
    }

    @Test
    public void aCreateInDoubtKeepsItsType() throws Exception {
        servers.lost = "create";
        open(DAV_EMAIL, null);
        rename("Errands");
        pickType("Tasks");
        servers.cut = true;
        save().performClick();
        settle();
        assertTrue("it may be there already", shows(page(), "Tasks"));
        assertFalse(rowOf("Type").hasOnClickListeners());

        servers.unlistable = false;
        save().performClick();
        settle();
        assertEquals(
                List.of("create Errands for tasks", "recolor new3 #5E75D1"), servers.asked);
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aRefusedCreateKeepsItsTypeToSend() throws Exception {
        servers.refused = "create";
        open(DAV_EMAIL, null);
        rename("Errands");
        pickType("Tasks");
        save().performClick();
        settle();
        assertEquals("The server says no", said());
        assertTrue("nothing is there, so it changes", rowOf("Type").hasOnClickListeners());

        servers.refused = null;
        servers.asked.clear();
        save().performClick();
        settle();
        assertEquals("create Errands for tasks", servers.asked.get(0));
    }

    @Test
    public void aTypePickedIsAskedForBeforeThePageIsLeft() throws Exception {
        open(DAV_EMAIL, null);
        pickType("Tasks");
        host.onBackPressed();
        assertEquals("Discard your changes?", said());
        answer(AlertDialog.BUTTON_NEGATIVE);

        pickType("Events");
        host.onBackPressed();
        assertEquals("nothing left to lose", Panels.ACCOUNT, host.screen);
    }

    @Test
    public void deletingATaskListCountsItsTasks() throws Exception {
        servers.type(WORK, true);
        events.replaceCalendars(DAV_EMAIL, servers.of(DAV));
        open(DAV_EMAIL, WORK);
        press("Delete");
        settle();
        assertEquals(
                "Its tasks are deleted for good, for you and for everyone it is shared with.",
                said());
    }

    @Test
    public void aCalendarOnMicrosoftHasNoPeople() throws Exception {
        open(GRAPH_EMAIL, GRAPH + "/main");
        assertEquals(List.of("Name", "Agenda", "Color"), texts(page()).subList(0, 3));
        assertEquals(4, texts(page()).size());
        assertEquals("the default one stays", List.of(), bar());

        open(GRAPH_EMAIL, GRAPH + "/team");
        assertEquals(List.of("Name", "Team", "Color", "Blue"), texts(page()));
        assertEquals(List.of("Delete"), bar());

        press("Delete");
        settle();
        assertEquals(
                "It may be shared, which the app does not read",
                "Its events are deleted for good, for you and for everyone it is shared with.",
                said());
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertEquals(List.of("delete team"), servers.asked);
        assertFalse(roster(GRAPH_EMAIL).contains("Team"));
    }

    @Test
    public void aCalendarSharedOnMicrosoftTakesANameAndNothingElse() throws Exception {
        open(GRAPH_EMAIL, GRAPH + "/bruno");

        assertTrue(shows(page(), "Shared by " + BRUNO + ". This name is yours alone."));
        assertEquals("neither deleted nor removed", List.of(), bar());
        assertFalse(rowOf("Color").hasOnClickListeners());
        assertTrue(rowOf("Name").hasOnClickListeners());
    }

    @Test
    public void aHueWhoseAnswerWasLostIsReadOffTheListing() throws Exception {
        servers.lost = "recolor";
        open(GRAPH_EMAIL, GRAPH + "/team");
        pickHue("Violet");
        save().performClick();
        settle();

        assertEquals(List.of("recolor team #A670CC"), servers.asked);
        assertEquals("it landed, so the page is done", Panels.ACCOUNT, host.screen);
        open(GRAPH_EMAIL, GRAPH + "/team");
        assertTrue("and the hue picked is the one shown", shows(page(), "Violet"));
    }

    @Test
    public void aCalendarIsCreatedOnAServerThatSharesNone() throws Exception {
        for (String email : List.of(GRAPH_EMAIL, JMAP_EMAIL)) {
            servers.asked.clear();
            servers.refused = "recolor";
            open(email, null);
            rename("Books");
            save().performClick();
            settle();

            assertEquals(
                    "Saved: the calendar.\n\nThe rest was not: The server says no",
                    said());
            assertTrue(roster(email).contains("Books"));
            assertEquals(List.of("Delete"), bar());

            servers.refused = null;
            save().performClick();
            settle();
            assertEquals(3, servers.asked.size());
            assertEquals(Panels.ACCOUNT, host.screen);
        }
    }

    @Test
    public void aCalendarOnJmapIsDeletedOrTakenOffTheList() throws Exception {
        open(JMAP_EMAIL, JMAP + "/u1/trips");
        assertEquals(List.of("Name", "Trips", "Color", "Green"), texts(page()));
        assertEquals(List.of("Delete"), bar());

        open(JMAP_EMAIL, JMAP + "/u1/choir");
        assertTrue(shows(page(), "This name and color are yours alone."));
        assertEquals(List.of("Remove from list"), bar());
        press("Remove from list");
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();

        assertEquals(List.of("unlist choir"), servers.asked);
        assertEquals(List.of("Trips"), roster(JMAP_EMAIL));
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
        assertEquals("nothing before the answer", List.of(), servers.asked);
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();

        assertEquals(List.of("unlist " + CLUB), servers.asked);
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
        assertEquals("nothing before Save", List.of(), servers.asked);
        save().performClick();
        settle();

        assertEquals(
                List.of(
                        "rename family Home",
                        "recolor family #A670CC",
                        "share family ana@example.net writer"),
                servers.asked);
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

        assertEquals(List.of("rename family Home"), servers.asked);
        assertEquals("#7bd148", servers.calendars.get(ManagedCalendars.url(FAMILY)).color());
    }

    @Test
    public void aPersonsRoleIsChangedAndTheirAccessTakenAway() throws Exception {
        servers.people
                .get(ManagedCalendars.url(FAMILY))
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
                servers.asked);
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
        assertEquals(List.of(), servers.asked);
    }

    @Test
    public void offlineNothingIsSentAndThePageKeepsWhatWasTyped() throws Exception {
        open(FAMILY);
        rename("Home");
        offline();
        save().performClick();
        settle();

        assertEquals("This needs a connection. Nothing was sent.", said());
        assertEquals(List.of(), servers.asked);
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(shows(page(), "Home"));
        assertTrue(save().isEnabled());
        assertTrue(roster().contains("Family"));

        press("Delete");
        settle();
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertEquals("This needs a connection. Nothing was sent.", said());
        assertEquals(List.of(), servers.asked);
    }

    @Test
    public void aRefusalIsSaidOnThePageWhichKeepsWhatWasTyped() throws Exception {
        servers.refused = "rename";
        open(FAMILY);
        rename("Home");
        save().performClick();
        settle();

        assertEquals("The server says no", said());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(shows(page(), "Home"));
        assertTrue(save().isEnabled());
        assertTrue(roster().contains("Family"));
    }

    @Test
    public void aSaveStoppedHalfwaySaysWhatWasDoneAndSendsTheRestAlone() throws Exception {
        servers.refused = "recolor";
        open(FAMILY);
        rename("Home");
        pickHue("Pink");
        share("ana@example.net", "See events");
        save().performClick();
        settle();

        assertEquals("Saved: its name.\n\nThe rest was not: The server says no", said());
        assertEquals("the refusal stops the rest", 2, servers.asked.size());
        assertTrue(roster().contains("Home"));
        assertTrue(shows(page(), "Home"));
        assertTrue(shows(page(), "Pink"));
        assertTrue(shows(page(), "ana@example.net"));

        servers.refused = null;
        servers.asked.clear();
        save().performClick();
        settle();
        assertEquals(
                List.of("recolor family #E0709F", "share family ana@example.net reader"),
                servers.asked);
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

        assertEquals(List.of("create Books", "recolor new6 #5E75D1"), servers.asked);
        assertTrue(roster().contains("Books"));
        assertTrue(
                MergedFilter.of(context, PimDomain.CALENDAR).ticked(EMAIL, id("new6")));
        assertTrue("on the phone too", CalendarRows.shown(context).contains(id("new6")));
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aCreateWhoseAnswerWasLostMakesOneCalendar() throws Exception {
        servers.lost = "create";
        open(null);
        rename("Books");
        servers.cut = true;
        save().performClick();
        settle();
        assertEquals(
                "No answer came, so it may have gone through. The next try looks first.", said());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);

        save().performClick();
        settle();
        assertEquals("still unlisted, nothing sent again", List.of("create Books"), servers.asked);

        servers.unlistable = false;
        rename("My books");
        save().performClick();
        settle();
        assertEquals(
                List.of("create Books", "rename new6 My books", "recolor new6 #5E75D1"),
                servers.asked);
        assertEquals(Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aChangeWhoseAnswerWasLostIsReadOffTheListing() throws Exception {
        servers.lost = "rename";
        open(FAMILY);
        rename("Home");
        save().performClick();
        settle();

        assertEquals(List.of("rename family Home"), servers.asked);
        assertTrue(roster().contains("Home"));
        assertEquals("it landed, so the page is done", Panels.ACCOUNT, host.screen);
    }

    @Test
    public void aCalendarGoneFromTheServerClosesItsPage() throws Exception {
        open(FAMILY);
        servers.calendars.remove(ManagedCalendars.url(FAMILY));
        servers.refused = "rename";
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
        servers.event(FAMILY, "one");
        servers.event(FAMILY, "two");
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
        assertEquals("nothing before the answer", List.of(), servers.asked);

        press("Delete");
        settle();
        answer(AlertDialog.BUTTON_POSITIVE);
        settle();
        assertEquals(List.of("delete family"), servers.asked);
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
        servers.event(FAMILY, "one");
        servers.event(FAMILY, "two");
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
        assertEquals(List.of(), servers.asked);
        assertEquals(1, events.loadEvents().size());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
    }

    @Test
    public void anEditOfThePhonesCalendarAppIsOwedToo() throws Exception {
        servers.event(CLUB, "one");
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
        assertEquals(List.of(), servers.asked);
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

        assertEquals(List.of(), servers.asked);
        assertEquals("Wait for the sync to finish", ShadowToast.getTextOfLatestToast());
        assertEquals(Panels.CALENDAR_PAGE, host.screen);
        assertTrue(roster().contains("Family"));
    }

    @Test
    public void aListingReadBeforeACreateDoesNotUndoIt() throws Exception {
        open(null);
        rename("Books");
        CountDownLatch answer = new CountDownLatch(1);
        servers.read = new CountDownLatch(1);
        servers.answer = answer;
        host.sync.syncCalendars();
        assertTrue(servers.read.await(10, TimeUnit.SECONDS));

        save().performClick();
        // NOTE: time for the save to go past the pass's listing, were nothing
        // to hold it back.
        Thread.sleep(400);
        answer.countDown();
        settle();

        assertTrue(roster().contains("Books"));
    }

    private static String id(String calendar) {
        return id(EMAIL, ManagedCalendars.url(calendar));
    }

    /** The collection id of an account's calendar, by its address. */
    private static String id(String email, String url) {
        return PimdirAccount.collectionId(
                new PimdirAccount(RuntimeEnvironment.getApplication()).idOf(email), url);
    }

    /** The names of the Google account's calendars ({@link #roster(String)}). */
    private List<String> roster() {
        return roster(EMAIL);
    }

    /** The names of an account's calendars, as every list reads them. */
    private List<String> roster(String email) {
        List<String> names = new ArrayList<>();
        for (EventStore.StoredCalendar calendar : events.loadCalendars()) {
            if (calendar.accountEmail.equals(email)) {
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
        servers.event("unsent", "lunch");
        new CalendarStager(pimdir, Clients.real())
                .mutateAdd(
                        id(calendar),
                        "lunch.ics",
                        servers.events.get(ManagedCalendars.url("unsent")).get("lunch"),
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
        open(EMAIL, calendar == null ? null : ManagedCalendars.url(calendar));
    }

    /** Opens the page of any account's calendar, by its address. */
    private void open(String email, String url) throws Exception {
        ((AccountSettings) field(host, "accountSettings")).open(email);
        ((CalendarPage) field(host, "calendarPage"))
                .open(email, url == null ? null : id(email, url));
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

    private void pickType(String type) {
        rowOf("Type").performClick();
        idle();
        ViewGroup rows = ShadowAlertDialog.getLatestAlertDialog().findViewById(R.id.picker_rows);
        assertEquals(List.of("Events", "Tasks"), texts(rows));
        choice(rows, type).performClick();
        idle();
    }

    private void pickHue(String hue) {
        rowOf("Color").performClick();
        idle();
        ViewGroup rows = ShadowAlertDialog.getLatestAlertDialog().findViewById(R.id.picker_rows);
        assertEquals(8, rows.getChildCount());
        choice(rows, hue).performClick();
        idle();
    }

    /** The row of a dialog's choice, which takes the tap on its text. */
    private static View choice(ViewGroup rows, String text) {
        View row = find(rows, text);
        while (row.getParent() != rows) {
            row = (View) row.getParent();
        }
        return row;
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
