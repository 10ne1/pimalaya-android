package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.Manifest;
import android.app.NotificationManager;
import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkInfo;
import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Account;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.CalendarClient;
import org.pimalaya.client.Clients;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.MailClient;
import org.pimalaya.client.MailPage;
import org.pimalaya.client.MailRequest;
import org.pimalaya.client.MailSession;
import org.pimalaya.client.MailWire;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.MessageRef;
import org.pimalaya.client.MessageSources;
import org.pimalaya.client.OfflineClient;
import org.pimalaya.client.Transport;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStager;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MailWindow;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.setup.WrongGrantTest;
import org.pimalaya.sync.BackgroundCheck;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Host;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowNetworkInfo;

/**
 * {@link UploadJob}'s {@code uploading} flag around {@code releaseSync}: a
 * second upload waiting on the sync lock keeps the flag up for its whole run,
 * and a pull asked meanwhile waits for it rather than being dropped.
 */
@RunWith(RobolectricTestRunner.class)
public class UploadJobTest {
    private static final String JANE = "jane@example.org";

    private Context context;
    private App app;
    private PimdirDb pimdir;
    private MailStore mail;
    private SecureStore store;
    private ServerSocket server;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        context = RuntimeEnvironment.getApplication();
        app = App.of(context);
        pimdir = app.pimdir();
        mail = new MailStore(context, pimdir);
        store = new SecureStore(context);
    }

    @After
    public void tearDown() throws Exception {
        if (server != null) {
            server.close();
        }
        pimdir.locks().onRelease(null);
        app.state.onUploadEnd.clear();
        app.state.uploading = false;
        app.state.onScreen = false;
        Transport.allowWaits();
    }

    private void connect(int port) {
        store.connect(
                JANE,
                PimDomain.MAIL,
                "imaps://127.0.0.1:" + port,
                "smtp://127.0.0.1:1",
                AccountCredential.password(JANE, "secret"));
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent")));
    }

    private SyncCoordinator coordinator(Counted io) throws Exception {
        AppUploadingHost host = Robolectric.buildActivity(AppUploadingHost.class).get();
        java.lang.reflect.Field field = Host.class.getField("io");
        field.setAccessible(true);
        field.set(host, io);
        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        pimdir,
                        app.cards(),
                        store,
                        mail,
                        new EventStore(context, pimdir),
                        Clients.real());
        return new SyncCoordinator(host, parts, host);
    }

    @Test
    public void aSecondUploadWaitingOnTheLockKeepsUploadingTrueAndHoldsAPullUntilItEnds()
            throws Exception {
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        connect(server.getLocalPort());
        MailFixtures.draft(context, pimdir, JANE, "Lunch");

        Counted io = new Counted();
        SyncCoordinator sync = coordinator(io);
        app.state.onUploadEnd.add(sync::uploadEnded);

        CountDownLatch firstConnected = new CountDownLatch(1);
        CountDownLatch finishFirst = new CountDownLatch(1);
        CountDownLatch secondConnected = new CountDownLatch(1);
        CountDownLatch finishSecond = new CountDownLatch(1);

        Thread accept =
                new Thread(
                        () -> {
                            try (Socket first = server.accept()) {
                                firstConnected.countDown();
                                finishFirst.await(5, TimeUnit.SECONDS);
                            } catch (IOException | InterruptedException ignored) {
                            }
                            try (Socket second = server.accept()) {
                                secondConnected.countDown();
                                finishSecond.await(5, TimeUnit.SECONDS);
                            } catch (IOException | InterruptedException ignored) {
                            }
                        },
                        "upload-test-server");
        accept.start();

        AtomicInteger releases = new AtomicInteger();
        pimdir.locks()
                .onRelease(
                        () -> {
                            if (releases.incrementAndGet() == 1) {
                                try {
                                    secondConnected.await(5, TimeUnit.SECONDS);
                                } catch (InterruptedException ignored) {
                                    Thread.currentThread().interrupt();
                                }
                            }
                        });

        UploadJob firstJob = Robolectric.buildService(UploadJob.class).create().get();
        UploadJob secondJob = Robolectric.buildService(UploadJob.class).create().get();
        CountDownLatch firstDone = new CountDownLatch(1);
        CountDownLatch secondDone = new CountDownLatch(1);
        AtomicReference<Throwable> error = new AtomicReference<>();

        Thread t1 =
                new Thread(
                        () -> {
                            try {
                                firstJob.run();
                            } catch (Throwable thrown) {
                                error.compareAndSet(null, thrown);
                            } finally {
                                firstDone.countDown();
                            }
                        },
                        "upload-1");
        Thread t2 =
                new Thread(
                        () -> {
                            try {
                                secondJob.run();
                            } catch (Throwable thrown) {
                                error.compareAndSet(null, thrown);
                            } finally {
                                secondDone.countDown();
                            }
                        },
                        "upload-2");

        t1.start();
        assertTrue("first upload connected", firstConnected.await(5, TimeUnit.SECONDS));
        assertTrue("uploading is true during first upload", app.state.uploading);

        sync.syncMail(null);
        assertFalse("pull waits while first upload runs", sync.isSyncing());
        assertEquals(0, io.tasks);

        t2.start();
        finishFirst.countDown();
        assertTrue("second upload connected", secondConnected.await(5, TimeUnit.SECONDS));
        assertTrue("first upload finished", firstDone.await(5, TimeUnit.SECONDS));

        assertTrue("uploading stays true while second upload runs", app.state.uploading);
        assertFalse("pull still waits while second upload runs", sync.isSyncing());
        assertEquals(0, io.tasks);

        finishSecond.countDown();
        assertTrue("second upload finished", secondDone.await(5, TimeUnit.SECONDS));
        accept.join(5000);
        assertNull(error.get());

        assertFalse("uploading is false after second upload", app.state.uploading);
        assertTrue("pull runs once second upload ends", sync.isSyncing());
        assertEquals(1, io.tasks);
        pimdir.locks().releaseSync();
    }

    @Test
    public void aSingleUploadClearsUploadingBeforeReleasingTheLockAndRunsAHeldPull()
            throws Exception {
        server = new ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"));
        connect(server.getLocalPort());
        MailFixtures.draft(context, pimdir, JANE, "Lunch");

        Counted io = new Counted();
        SyncCoordinator sync = coordinator(io);
        app.state.onUploadEnd.add(sync::uploadEnded);

        CountDownLatch connected = new CountDownLatch(1);
        CountDownLatch finish = new CountDownLatch(1);
        Thread accept =
                new Thread(
                        () -> {
                            try (Socket socket = server.accept()) {
                                connected.countDown();
                                finish.await(5, TimeUnit.SECONDS);
                            } catch (IOException | InterruptedException ignored) {
                            }
                        },
                        "upload-single-server");
        accept.start();

        AtomicBoolean seenAtRelease = new AtomicBoolean(true);
        AtomicInteger releases = new AtomicInteger();
        pimdir.locks()
                .onRelease(
                        () -> {
                            if (releases.incrementAndGet() == 1) {
                                seenAtRelease.set(app.state.uploading);
                            }
                        });

        UploadJob job = Robolectric.buildService(UploadJob.class).create().get();
        CountDownLatch done = new CountDownLatch(1);
        new Thread(
                        () -> {
                            try {
                                job.run();
                            } finally {
                                done.countDown();
                            }
                        },
                        "upload-single")
                .start();

        assertTrue(connected.await(5, TimeUnit.SECONDS));
        assertTrue(app.state.uploading);
        sync.syncMail(null);
        assertFalse(sync.isSyncing());

        finish.countDown();
        assertTrue(done.await(5, TimeUnit.SECONDS));
        accept.join(5000);

        assertFalse("uploading is cleared before releaseSync", seenAtRelease.get());
        assertFalse(app.state.uploading);
        assertTrue("held pull runs once upload ends", sync.isSyncing());
        assertEquals(1, io.tasks);
        pimdir.locks().releaseSync();
    }

    @Test
    public void anIdleUploadLeavesUploadingFalse() {
        UploadJob job = Robolectric.buildService(UploadJob.class).create().get();
        assertFalse(job.run());
        assertFalse(app.state.uploading);
    }

    private SyncPasses setupRestoreScenario(FakeMail fake) throws Exception {
        shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS);
        shadowOf(context.getSystemService(ConnectivityManager.class))
                .setActiveNetworkInfo(
                        ShadowNetworkInfo.newInstance(
                                NetworkInfo.DetailedState.CONNECTED,
                                ConnectivityManager.TYPE_WIFI,
                                0,
                                true,
                                NetworkInfo.State.CONNECTED));
        store.connect(
                JANE,
                PimDomain.MAIL,
                "imaps://imap.example.org:993",
                "smtps://smtp.example.org:465",
                AccountCredential.password(JANE, "secret"));
        mail.replaceMailboxes(
                JANE,
                List.of(
                        new Mailbox("INBOX", "inbox"),
                        new Mailbox("Drafts", "drafts"),
                        new Mailbox("Sent", "sent"),
                        new Mailbox("Trash", "trash")));
        String accountId = new PimdirAccount(context).idOf(JANE);
        MailWindow.set(context, accountId, "2026-10-01T00:00:00Z");

        String inbox = mail.collectionOf(JANE, "INBOX");
        String trash = mail.collectionOf(JANE, "Trash");
        setCoverage(inbox, "2026-10-01T00:00:00Z");
        setCoverage(trash, "2026-10-01T00:00:00Z");
        seedMessage(inbox, "existing", "2026-10-07T08:00:00Z", true);
        seedMessage(trash, "restored", "2026-10-08T09:00:00Z", false);

        Clients clients =
                new Clients(
                        new AccountClient(),
                        new ContactClient(),
                        new CalendarClient(),
                        fake,
                        new OfflineClient());
        MailStore.StoredMessage trashed = mail.message(trash, "restored");
        assertNotNull(trashed);
        new MailStager(pimdir, clients).stageMove(trashed, inbox);

        fake.pages.put("Trash", page(new JSONArray()));
        fake.pages.put(
                "INBOX",
                page(
                        new JSONArray()
                                .put(named("arrived", "2026-10-09T10:00:00Z", false))
                                .put(named("restored", "2026-10-08T09:00:00Z", false).put("handle", "77"))
                                .put(named("existing", "2026-10-07T08:00:00Z", true))));

        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        pimdir,
                        app.cards(),
                        store,
                        mail,
                        new EventStore(context, pimdir),
                        clients);
        return new SyncPasses(context, parts, SyncPasses.HEADLESS);
    }

    private void setCoverage(String collection, String since) throws JSONException {
        JSONObject scope = new JSONObject().put("since", since);
        JSONArray writes =
                new JSONArray()
                        .put(
                                new JSONObject()
                                        .put("op", "openRound")
                                        .put("collection", collection)
                                        .put("scope", scope))
                        .put(
                                new JSONObject()
                                        .put("op", "closeRound")
                                        .put("collection", collection)
                                        .put("coverage", scope));
        assertEquals(
                "{}",
                new MailStager(pimdir, Clients.real())
                        .serve(new JSONObject().put("op", "write").put("writes", writes).toString()));
    }

    private void seedMessage(String collection, String handle, String date, boolean seen)
            throws JSONException {
        JSONArray flags = new JSONArray();
        if (seen) {
            flags.put("\\Seen");
        }
        JSONObject placement =
                new JSONObject()
                        .put("collection", collection)
                        .put("handle", handle)
                        .put("linkId", handle)
                        .put("level", "meta")
                        .put("status", "clean")
                        .put(
                                "summary",
                                PimdirSummary.mail(
                                        handle + "@example.org",
                                        "Subject " + handle,
                                        "Ann",
                                        "ann@example.org",
                                        null,
                                        date,
                                        0,
                                        false))
                        .put("sortKey", PimdirSummary.mailSortKey(date))
                        .put("flags", flags)
                        .put("base", new JSONObject().put("flags", flags));
        JSONArray writes =
                new JSONArray().put(new JSONObject().put("op", "upsert").put("placement", placement));
        assertEquals(
                "{}",
                new MailStager(pimdir, Clients.real())
                        .serve(new JSONObject().put("op", "write").put("writes", writes).toString()));
    }

    private static JSONObject page(JSONArray items) throws JSONException {
        return new JSONObject()
                .put("items", items)
                .put("vanished", new JSONArray())
                .put("complete", true)
                .put("last", true)
                .put("checkpoint", "cp-2");
    }

    private static JSONObject named(String handle, String date, boolean seen) throws JSONException {
        JSONArray flags = new JSONArray();
        if (seen) {
            flags.put("\\Seen");
        }
        return new JSONObject()
                .put("handle", handle)
                .put("flags", flags)
                .put("linkId", handle)
                .put(
                        "summary",
                        PimdirSummary.mail(
                                handle + "@example.org",
                                "Subject " + handle,
                                "Ann",
                                "ann@example.org",
                                null,
                                date,
                                0,
                                false))
                .put("sortKey", PimdirSummary.mailSortKey(date));
    }

    @Test
    public void anUploadWithARestoreNotifiesNewMailOnceAndSkipsRestoredMessage() throws Exception {
        FakeMail fake = new FakeMail();
        SyncPasses passes = setupRestoreScenario(fake);
        BackgroundCheck.setNotifies(context, JANE, true);
        app.state.onScreen = false;

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        UploadJob job = Robolectric.buildService(UploadJob.class).create().get();
        assertFalse(job.run(passes));

        String inbox = mail.collectionOf(JANE, "INBOX");
        assertEquals("inbox listed by upload", 1, fake.inboxListings);
        assertNotNull("new mail arrived in store", mail.message(inbox, "arrived"));
        assertNotNull(
                "new mail notified",
                shadowOf(manager).getNotification((inbox + "/arrived").hashCode()));
        assertNull(
                "restored message not notified",
                shadowOf(manager).getNotification((inbox + "/restored").hashCode()));
        assertNull(
                "existing message not notified",
                shadowOf(manager).getNotification((inbox + "/existing").hashCode()));
        assertNotNull("group summary posted", shadowOf(manager).getNotification(JANE.hashCode()));
        assertEquals(2, shadowOf(manager).getAllNotifications().size());

        manager.cancelAll();
        BackgroundCheck.run(
                context,
                passes,
                () -> false,
                (email, arrived) -> BackgroundJob.notify(context, email, arrived));
        assertEquals("inbox listed again by background check", 2, fake.inboxListings);
        assertTrue("background check does not notify a second time", shadowOf(manager).getAllNotifications().isEmpty());
    }

    @Test
    public void anUploadWhileOnScreenDoesNotNotify() throws Exception {
        FakeMail fake = new FakeMail();
        SyncPasses passes = setupRestoreScenario(fake);
        BackgroundCheck.setNotifies(context, JANE, true);
        app.state.onScreen = true;

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        UploadJob job = Robolectric.buildService(UploadJob.class).create().get();
        assertFalse(job.run(passes));

        String inbox = mail.collectionOf(JANE, "INBOX");
        assertNotNull("new mail arrived in store", mail.message(inbox, "arrived"));
        assertTrue("no notification while on screen", shadowOf(manager).getAllNotifications().isEmpty());
    }

    @Test
    public void anUploadWithNotificationsOffDoesNotNotify() throws Exception {
        FakeMail fake = new FakeMail();
        SyncPasses passes = setupRestoreScenario(fake);
        BackgroundCheck.setNotifies(context, JANE, false);
        app.state.onScreen = false;

        NotificationManager manager = context.getSystemService(NotificationManager.class);
        UploadJob job = Robolectric.buildService(UploadJob.class).create().get();
        assertFalse(job.run(passes));

        String inbox = mail.collectionOf(JANE, "INBOX");
        assertNotNull("new mail arrived in store", mail.message(inbox, "arrived"));
        assertTrue("no notification when notifications are off", shadowOf(manager).getAllNotifications().isEmpty());
    }

    private static final class FakeMail extends MailClient {
        final Map<String, JSONObject> pages = new HashMap<>();
        int inboxListings;

        @Override
        public MailSession open(Account account) {
            return MailWire.session(account);
        }

        @Override
        public List<Mailbox> listMailboxes(MailSession session) {
            return List.of(
                    new Mailbox("INBOX", "inbox"),
                    new Mailbox("Drafts", "drafts"),
                    new Mailbox("Sent", "sent"),
                    new Mailbox("Trash", "trash"));
        }

        @Override
        public MailPage enumerateMailbox(MailSession session, String mailbox, MailRequest request) {
            if ("INBOX".equals(mailbox)) {
                inboxListings++;
            }
            JSONObject page = pages.get(mailbox);
            if (page != null) {
                return MailWire.page(page);
            }
            try {
                return MailWire.page(UploadJobTest.page(new JSONArray()));
            } catch (JSONException failure) {
                throw new AssertionError(failure);
            }
        }

        @Override
        public String relocate(MailSession session, MessageRef message, String target) {
            return null;
        }

        @Override
        public MessageSources fetchSources(
                MailSession session, String mailbox, List<String> handles, File dir) {
            return new MessageSources(List.of(), List.of());
        }
    }

    /** Host whose uploading state reads {@link AppState#uploading}. */
    public static class AppUploadingHost extends WrongGrantTest.FlowHost {
        @Override
        public boolean uploading() {
            return App.of(this).state.uploading;
        }
    }

    /** An executor counting its tasks, so nothing reaches the network. */
    private static final class Counted extends AbstractExecutorService {
        int tasks;

        @Override
        public void execute(Runnable task) {
            tasks++;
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
