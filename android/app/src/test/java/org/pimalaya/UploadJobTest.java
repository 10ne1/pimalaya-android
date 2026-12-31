package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Clients;
import org.pimalaya.client.Mailbox;
import org.pimalaya.client.Transport;
import org.pimalaya.mail.MailFixtures;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.setup.WrongGrantTest;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Host;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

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
