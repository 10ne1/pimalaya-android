package org.pimalaya;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.client.Transport;
import org.pimalaya.pimdir.Locks;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * {@link BackgroundJob}'s stop and sync-lock handling: a reused instance starts
 * unstopped, an upload holding the sync lock makes the check wait (still
 * respecting app open and job stop), and any other sync makes it give up at
 * once.
 */
@RunWith(RobolectricTestRunner.class)
public class BackgroundJobTest {
    private App app;
    private Locks locks;

    @Before
    public void setUp() {
        FakeAndroidKeyStore.install();
        Context context = RuntimeEnvironment.getApplication();
        app = App.of(context);
        locks = app.pimdir().locks();
        app.state.onScreen = false;
        app.state.uploading = false;
        app.state.backgroundRunning = false;
        app.state.backgroundRan = 0;
        app.state.onBackgroundEnd.clear();
    }

    @After
    public void tearDown() {
        app.state.onScreen = false;
        app.state.uploading = false;
        app.state.backgroundRunning = false;
        app.state.backgroundRan = 0;
        app.state.onBackgroundEnd.clear();
        Transport.allowWaits();
    }

    private static void awaitWaiting(Thread thread, CountDownLatch done) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (done.getCount() > 0
                && thread.getState() != Thread.State.TIMED_WAITING
                && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
    }

    @Test
    public void aReusedJobStartsUnstoppedWithItsWaitsAllowed() throws Exception {
        BackgroundJob job = Robolectric.buildService(BackgroundJob.class).create().get();
        job.onStopJob(null);
        assertTrue(job.stopped());

        job.begin();

        assertFalse("the stop was the last run's", job.stopped());
        try (Transport transport = new Transport()) {
            assertTrue("waits run again", transport.pause(20));
        }
    }

    @Test
    public void anUploadUnderWayMakesTheCheckWaitAndThenRun() throws Exception {
        AtomicBoolean ended = new AtomicBoolean();
        app.state.onBackgroundEnd.add(() -> ended.set(true));

        assertTrue(locks.takeSync());
        app.state.uploading = true;

        BackgroundJob job = Robolectric.buildService(BackgroundJob.class).create().get();
        job.begin();
        CountDownLatch done = new CountDownLatch(1);
        Thread worker =
                new Thread(
                        () -> {
                            try {
                                job.run();
                            } finally {
                                done.countDown();
                            }
                        },
                        "bg-wait-upload");
        worker.start();

        awaitWaiting(worker, done);
        assertEquals("check waits while upload holds the lock", 1, done.getCount());
        assertEquals(0, app.state.backgroundRan);
        assertFalse(ended.get());

        app.state.uploading = false;
        locks.releaseSync();

        assertTrue("check finishes once upload ends", done.await(5, TimeUnit.SECONDS));
        assertTrue("check ran", app.state.backgroundRan > 0);
        assertTrue("onBackgroundEnd fired", ended.get());
        assertTrue("sync lock is free again", locks.takeSync());
        locks.releaseSync();
    }

    @Test
    public void openingTheAppDuringTheWaitSkipsTheCheckAndFreesTheLock() throws Exception {
        AtomicBoolean ended = new AtomicBoolean();
        app.state.onBackgroundEnd.add(() -> ended.set(true));

        assertTrue(locks.takeSync());
        app.state.uploading = true;

        BackgroundJob job = Robolectric.buildService(BackgroundJob.class).create().get();
        job.begin();
        CountDownLatch done = new CountDownLatch(1);
        Thread worker =
                new Thread(
                        () -> {
                            try {
                                job.run();
                            } finally {
                                done.countDown();
                            }
                        },
                        "bg-wait-onscreen");
        worker.start();

        awaitWaiting(worker, done);
        assertEquals("check waits while upload holds the lock", 1, done.getCount());

        app.state.onScreen = true;
        app.state.uploading = false;
        locks.releaseSync();

        assertTrue("check returns once upload ends", done.await(5, TimeUnit.SECONDS));
        assertEquals("check did not run", 0, app.state.backgroundRan);
        assertFalse(ended.get());
        assertTrue("sync lock is free again", locks.takeSync());
        locks.releaseSync();
    }

    @Test
    public void stoppingDuringTheWaitEndsTheWaitSkipsTheCheckAndFreesTheLock() throws Exception {
        AtomicBoolean ended = new AtomicBoolean();
        AtomicBoolean interruptedAfter = new AtomicBoolean(true);
        app.state.onBackgroundEnd.add(() -> ended.set(true));

        assertTrue(locks.takeSync());
        app.state.uploading = true;

        BackgroundJob job = Robolectric.buildService(BackgroundJob.class).create().get();
        job.begin();
        CountDownLatch done = new CountDownLatch(1);
        Thread worker =
                new Thread(
                        () -> {
                            try {
                                job.run();
                                interruptedAfter.set(Thread.currentThread().isInterrupted());
                            } finally {
                                done.countDown();
                            }
                        },
                        "bg-wait-stop");
        worker.start();

        awaitWaiting(worker, done);
        assertEquals("check waits while upload holds the lock", 1, done.getCount());

        job.onStopJob(null);

        assertTrue("stop ends the wait at once", done.await(5, TimeUnit.SECONDS));
        assertEquals("check did not run", 0, app.state.backgroundRan);
        assertFalse(ended.get());
        assertFalse("interrupt flag cleared", interruptedAfter.get());

        app.state.uploading = false;
        locks.releaseSync();
        assertTrue("sync lock is free", locks.takeSync());
        locks.releaseSync();
    }

    @Test
    public void anotherSyncHoldingTheLockReturnsAtOnce() throws Exception {
        AtomicBoolean ended = new AtomicBoolean();
        app.state.onBackgroundEnd.add(() -> ended.set(true));

        assertTrue(locks.takeSync());
        try {
            BackgroundJob job = Robolectric.buildService(BackgroundJob.class).create().get();
            job.begin();
            CountDownLatch done = new CountDownLatch(1);
            new Thread(
                            () -> {
                                try {
                                    job.run();
                                } finally {
                                    done.countDown();
                                }
                            },
                            "bg-other-sync")
                    .start();

            assertTrue("returns at once without waiting", done.await(5, TimeUnit.SECONDS));
            assertEquals("check did not run", 0, app.state.backgroundRan);
            assertFalse(ended.get());
            assertFalse("other sync still holds the lock", locks.takeSync());
        } finally {
            locks.releaseSync();
        }
    }
}
