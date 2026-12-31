package org.pimalaya.trash;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import android.os.Looper;
import android.view.View;
import android.widget.ListView;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.R;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Clients;
import org.pimalaya.client.Mailbox;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailList;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MailWindow;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.setup.WrongGrantTest;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.SyncDock;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowNetworkInfo;
import org.robolectric.shadows.ShadowToast;

/**
 * {@link DeletedItemsPage}'s "Show more" progress bar and row count across
 * every path through {@link SyncCoordinator#loadMore}.
 */
@RunWith(RobolectricTestRunner.class)
public class DeletedItemsPageTest {
    private static final String JANE = "jane@example.org";

    private Context context;
    private DeletedHost host;
    private Gate io;
    private PimdirDb pimdir;
    private MailStore mail;
    private SyncPasses passes;
    private SyncCoordinator sync;
    private DeletedItemsPage page;

    @Before
    public void setUp() throws Exception {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        setNetwork(ConnectivityManager.TYPE_WIFI);

        host = Robolectric.buildActivity(DeletedHost.class).get();
        host.setTheme(R.style.AppTheme);
        host.setContentView(R.layout.activity_main);
        host.dock = new SyncDock(host);
        io = new Gate();
        Field ioField = Host.class.getField("io");
        ioField.setAccessible(true);
        ioField.set(host, io);

        pimdir = new PimdirDb(context);
        mail = new MailStore(context, pimdir);
        SecureStore store = new SecureStore(context);
        store.connect(
                JANE,
                PimDomain.MAIL,
                "jmap://127.0.0.1:1",
                "smtp://127.0.0.1:1",
                AccountCredential.password(JANE, "secret"));
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Trash", "trash")));

        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        pimdir,
                        new CardStore(context, pimdir),
                        store,
                        mail,
                        new EventStore(context, pimdir),
                        Clients.real());
        passes = new SyncPasses(context, parts, SyncPasses.HEADLESS);
        sync = new SyncCoordinator(host, parts, host);
        page = new DeletedItemsPage(host, parts, passes, sync, null, domain -> {}, msg -> {});
        page.setUp();
    }

    @After
    public void tearDown() {
        pimdir.close();
    }

    private void setNetwork(int type) {
        shadowOf(context.getSystemService(ConnectivityManager.class))
                .setActiveNetworkInfo(
                        ShadowNetworkInfo.newInstance(
                                NetworkInfo.DetailedState.CONNECTED,
                                type,
                                0,
                                true,
                                NetworkInfo.State.CONNECTED));
    }

    private void openPage() {
        io.runImmediately = true;
        page.open();
        shadowOf(Looper.getMainLooper()).idle();
        io.runImmediately = false;
        io.recorded = 0;
        assertEquals(View.GONE, progress().getVisibility());
    }

    private View progress() {
        return host.findViewById(R.id.deleted_progress);
    }

    private void tapShowMore() {
        ListView list = host.findViewById(R.id.deleted_list);
        int last = list.getAdapter().getCount() - 1;
        assertTrue("Show more row present", last >= 0);
        list.performItemClick(null, last, list.getAdapter().getItemId(last));
        shadowOf(Looper.getMainLooper()).idle();
    }

    @SuppressWarnings("unchecked")
    private Integer shownMail() throws Exception {
        Field field = DeletedItemsPage.class.getDeclaredField("shown");
        field.setAccessible(true);
        Map<Integer, Integer> shown = (Map<Integer, Integer>) field.get(page);
        return shown.get(R.string.domain_mail);
    }

    private void setFillListing(boolean active) throws Exception {
        Field field = SyncCoordinator.class.getDeclaredField("listing");
        field.setAccessible(true);
        ((AtomicBoolean) field.get(sync)).set(active);
    }

    private void setListedSteps(List<MailList.Step> steps) throws Exception {
        Field listedField = DeletedItemsPage.class.getDeclaredField("listed");
        listedField.setAccessible(true);
        Object listed = listedField.get(page);
        Field stepsField = listed.getClass().getDeclaredField("steps");
        stepsField.setAccessible(true);
        stepsField.set(listed, steps);
    }

    @Test
    public void showMoreWhenMailIsNotAllowedLeavesProgressHiddenAndShownUnchanged()
            throws Exception {
        openPage();
        setNetwork(ConnectivityManager.TYPE_MOBILE);

        tapShowMore();

        assertEquals("progress stays hidden", View.GONE, progress().getVisibility());
        assertEquals("shown does not grow", null, shownMail());
        assertEquals("no step queued", 0, io.recorded);
        assertFalse(sync.isSyncing());
    }

    @Test
    public void showMoreWhenStartSyncIsRefusedLeavesProgressHiddenAndShownUnchanged()
            throws Exception {
        openPage();
        assertTrue(pimdir.locks().takeSync());
        try {
            tapShowMore();

            assertEquals("progress stays hidden", View.GONE, progress().getVisibility());
            assertEquals("shown does not grow", null, shownMail());
            assertEquals("no step queued", 0, io.recorded);
            assertFalse(sync.isSyncing());
        } finally {
            pimdir.locks().releaseSync();
        }
    }

    @Test
    public void showMoreWhenFillIsListingLeavesProgressHiddenAndShownUnchanged() throws Exception {
        openPage();
        MailWindow.set(context, passes.accountIdOf(JANE), "2026-01-01");
        setFillListing(true);
        setListedSteps(List.of(new MailList.Step(JANE, null)));

        tapShowMore();

        assertEquals("progress stays hidden", View.GONE, progress().getVisibility());
        assertEquals("shown does not grow", null, shownMail());
        assertEquals("no step queued", 0, io.recorded);
        assertEquals(
                host.getString(R.string.mail_more_filling), ShadowToast.getTextOfLatestToast());
        assertFalse(sync.isSyncing());
    }

    @Test
    public void showMoreWhileUploadingShowsProgressGrowsShownAndRunsAfterUpload()
            throws Exception {
        openPage();
        assertTrue(pimdir.locks().takeSync());
        host.uploading = true;

        tapShowMore();

        assertEquals("progress shows while waiting for upload", View.VISIBLE, progress().getVisibility());
        assertEquals("shown recorded for deferred step", Integer.valueOf(100), shownMail());
        assertEquals("step waits for upload", 0, io.recorded);
        assertFalse(sync.isSyncing());

        host.uploading = false;
        pimdir.locks().releaseSync();
        sync.uploadEnded();

        assertTrue("deferred step starts once upload ends", sync.isSyncing());
        assertEquals("deferred step queued", 1, io.recorded);
        pimdir.locks().releaseSync();
    }

    @Test
    public void showMoreWhenStepStartsShowsProgressAndGrowsShown() throws Exception {
        openPage();

        tapShowMore();

        assertEquals("progress shows for started step", View.VISIBLE, progress().getVisibility());
        assertEquals("shown recorded for started step", Integer.valueOf(100), shownMail());
        assertEquals("step queued", 1, io.recorded);
        assertTrue(sync.isSyncing());
        assertFalse(
                "loadMore returns false while a sync is already running",
                sync.loadMore(List.of(new MailList.Step(JANE, mail.trashCollectionOf(JANE)))));
        assertEquals("still one step queued", 1, io.recorded);
        pimdir.locks().releaseSync();
    }

    @Test
    public void showMoreWhileSyncIsHeldShowsToastAndLeavesProgressHidden() throws Exception {
        openPage();
        host.backgroundRunning = true;

        tapShowMore();

        assertEquals("progress stays hidden", View.GONE, progress().getVisibility());
        assertEquals("shown does not grow", null, shownMail());
        assertEquals("no step queued", 0, io.recorded);
        assertEquals(host.getString(R.string.sync_busy), ShadowToast.getTextOfLatestToast());
    }

    /** Host exposing uploading and background state to {@link SyncCoordinator}. */
    public static class DeletedHost extends WrongGrantTest.FlowHost {
        SyncDock dock;
        boolean uploading;
        boolean backgroundRunning;

        @Override
        public SyncDock dock() {
            return dock;
        }

        @Override
        public boolean uploading() {
            return uploading;
        }

        @Override
        public boolean backgroundRunning() {
            return backgroundRunning;
        }
    }

    /** Runs tasks immediately while opening the page, then counts sync tasks without running them. */
    private static final class Gate extends AbstractExecutorService {
        boolean runImmediately;
        int recorded;

        @Override
        public void execute(Runnable task) {
            if (runImmediately) {
                task.run();
            } else {
                recorded++;
            }
        }

        @Override
        public void shutdown() {}

        @Override
        public List<Runnable> shutdownNow() {
            return new ArrayList<>();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }
}
