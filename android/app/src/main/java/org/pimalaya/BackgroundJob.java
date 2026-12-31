package org.pimalaya;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.job.JobParameters;
import android.app.job.JobService;
import android.content.Context;
import android.content.Intent;
import android.util.Log;
import java.util.List;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Clients;
import org.pimalaya.client.Transport;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.Locks;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.sync.BackgroundCheck;
import org.pimalaya.sync.SyncPasses;

/**
 * The background check: syncs every account taking part, notifies new mail.
 *
 * <p>New is the unread inbox messages present after this run's mail pass and
 * not before ({@link BackgroundCheck}): anything wider would fire for every
 * older message a fill or a widened bound listed in between.
 */
public class BackgroundJob extends JobService {
    /** At most this many notifications per account per run, the newest. */
    private static final int BURST = 5;

    /** How long a run waits for an upload under way before giving up. */
    private static final long PATIENCE = 2 * 60 * 1000L;

    /** Guards {@link #waiting} against {@link #onStopJob}. */
    private final Object waitLock = new Object();

    private volatile boolean stopped;

    /** The thread waiting on an upload's sync lock, or null. */
    private Thread waiting;

    @Override
    public boolean onStartJob(JobParameters params) {
        begin();
        new Thread(
                        () -> {
                            try {
                                run();
                            } catch (Exception error) {
                                Log.w("pimalaya", "background check failed", error);
                            } finally {
                                // NOTE: the stop cut this run's waits alone.
                                Transport.allowWaits();
                                jobFinished(params, false);
                            }
                        },
                        "background-check")
                .start();
        return true;
    }

    /**
     * Readies a run: the system may reuse this instance after a stop, and a
     * stop landing between the last run's end and its {@code jobFinished}
     * left the waits cut, so neither outlives the run it was meant for.
     */
    void begin() {
        stopped = false;
        Transport.allowWaits();
    }

    /** Whether the system told this run to stop. */
    boolean stopped() {
        return stopped;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        stopped = true;
        synchronized (waitLock) {
            if (waiting != null) {
                waiting.interrupt();
            }
        }
        // NOTE: every thread of the run, pool workers included, gives up a
        // throttled server's wait at once; nothing is interrupted once the
        // run begins, so no write in progress is cut.
        Transport.stopWaits();
        return false;
    }

    void run() {
        App app = App.of(this);
        AppState state = app.state;
        // NOTE: a store of another draft is neither read nor written (pimdir
        // STORAGE §6): the screen says to reinstall, and nothing syncs.
        if (stopped || app.storeRefused()) {
            return;
        }
        // NOTE: the app on screen syncs on the user's word, and its lists
        // would not know what a run wrote under them.
        if (state.onScreen) {
            return;
        }
        Locks locks = app.pimdir().locks();
        if (!takeSync(locks, state)) {
            return;
        }
        if (stopped || state.onScreen || app.storeRefused()) {
            locks.releaseSync();
            return;
        }
        state.backgroundRunning = true;
        try {
            check(this);
            state.backgroundRan = System.currentTimeMillis();
        } finally {
            state.backgroundRunning = false;
            locks.releaseSync();
            for (Runnable ended : state.onBackgroundEnd) {
                ended.run();
            }
        }
    }

    /**
     * Takes the sync lock, waiting up to {@link #PATIENCE} when an upload holds
     * it; gives up at once when anything else does or the job is stopped.
     */
    private boolean takeSync(Locks locks, AppState state) {
        boolean uploading = state.uploading;
        if (locks.takeSync()) {
            return true;
        }
        if (!uploading && !state.uploading) {
            return false;
        }
        synchronized (waitLock) {
            if (stopped) {
                return false;
            }
            waiting = Thread.currentThread();
        }
        try {
            return locks.takeSync(PATIENCE);
        } finally {
            synchronized (waitLock) {
                waiting = null;
                Thread.interrupted();
            }
        }
    }

    private void check(Context context) {
        BackgroundCheck.run(
                context,
                passes(context),
                () -> stopped,
                (email, arrived) -> notify(context, email, arrived));
    }

    /** The passes of a run nobody watches, over the app's one store. */
    static SyncPasses passes(Context context) {
        PimdirDb pimdir = App.of(context).pimdir();
        CardStore base = App.of(context).cards();
        SecureStore store = new SecureStore(context);
        MailStore mail = new MailStore(context, pimdir);
        EventStore events = new EventStore(context, pimdir);
        Clients clients = Clients.real();
        return new SyncPasses(
                context,
                new SyncPasses.Parts(pimdir, base, store, mail, events, clients),
                SyncPasses.HEADLESS);
    }

    /** Notifies the newest {@link #BURST} arrivals under an account summary. */
    static void notify(Context context, String email, List<MailStore.StoredMessage> arrived) {
        if (arrived.isEmpty() || !BackgroundCheck.permitted(context)) {
            return;
        }
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        String channel = channel(manager, email, BackgroundCheck.detailsLocked(context));

        Intent launch =
                context.getPackageManager().getLaunchIntentForPackage(context.getPackageName());
        PendingIntent open =
                PendingIntent.getActivity(
                        context,
                        0,
                        launch,
                        PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);

        Notification.InboxStyle lines = new Notification.InboxStyle();
        for (MailStore.StoredMessage message :
                arrived.subList(0, Math.min(BURST, arrived.size()))) {
            String sender = sender(message);
            lines.addLine(sender + "  " + message.subject);
            manager.notify(
                    (message.collection + "/" + message.id).hashCode(),
                    new Notification.Builder(context, channel)
                            .setSmallIcon(R.drawable.ic_domain_mail)
                            .setContentTitle(sender)
                            .setContentText(message.subject)
                            .setSubText(email)
                            .setWhen(message.stamp)
                            .setShowWhen(true)
                            .setGroup(email)
                            .setAutoCancel(true)
                            .setContentIntent(open)
                            .setVisibility(Notification.VISIBILITY_PRIVATE)
                            .setPublicVersion(locked(context, channel, 1))
                            .build());
        }
        String count =
                context.getResources()
                        .getQuantityString(
                                R.plurals.notify_new_mail, arrived.size(), arrived.size());
        lines.setSummaryText(email);
        manager.notify(
                email.hashCode(),
                new Notification.Builder(context, channel)
                        .setSmallIcon(R.drawable.ic_domain_mail)
                        .setContentTitle(count)
                        .setSubText(email)
                        .setStyle(lines)
                        .setGroup(email)
                        .setGroupSummary(true)
                        .setAutoCancel(true)
                        .setContentIntent(open)
                        .setVisibility(Notification.VISIBILITY_PRIVATE)
                        .setPublicVersion(locked(context, channel, arrived.size()))
                        .build());
    }

    /** The account's channel for the lock-screen choice, the other deleted. */
    private static String channel(NotificationManager manager, String email, boolean details) {
        // NOTE: a channel's lock-screen visibility is fixed once it is made.
        String shown = "mail-" + email;
        String hidden = "hidden-mail-" + email;
        String other = details ? hidden : shown;
        if (manager.getNotificationChannel(other) != null) {
            manager.deleteNotificationChannel(other);
        }
        String id = details ? shown : hidden;
        NotificationChannel channel =
                new NotificationChannel(id, email, NotificationManager.IMPORTANCE_DEFAULT);
        if (!details) {
            channel.setLockscreenVisibility(Notification.VISIBILITY_PRIVATE);
        }
        manager.createNotificationChannel(channel);
        return id;
    }

    /** What a locked phone shows in place of {@code count} messages. */
    private static Notification locked(Context context, String channel, int count) {
        return new Notification.Builder(context, channel)
                .setSmallIcon(R.drawable.ic_domain_mail)
                .setContentTitle(
                        context.getResources()
                                .getQuantityString(R.plurals.notify_new_mail, count, count))
                .build();
    }

    private static String sender(MailStore.StoredMessage message) {
        return message.fromName == null || message.fromName.isEmpty()
                ? message.fromAddress
                : message.fromName;
    }
}
