package org.pimalaya.sync;

import android.app.job.JobInfo;
import android.app.job.JobScheduler;
import android.app.job.JobService;
import android.content.ComponentName;
import android.content.Context;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiConsumer;
import org.pimalaya.R;
import org.pimalaya.account.AccountActivation;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SyncScope;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.Outbox;
import org.pimalaya.mail.SendNews;

/**
 * What was written on the phone sent out by itself, on any network.
 *
 * <p>A message sent and a draft saved go out at once rather than at the next
 * sync, "Sync mail on mobile data" on or not. A job of Android's does it and
 * not the screen, so it goes on once the app is left, and waits for a network,
 * a reboot included. It names no delay: Android wakes a delayed job minutes
 * late.
 */
public final class MailUpload {
    /** The application naming the job that uploads. */
    public interface Owner {
        Class<? extends JobService> uploadJob();
    }

    /** The upload job's id with the scheduler. */
    public static final int JOB = 2;

    /**
     * The first wait before trying again, the least Android allows, doubled by
     * it each time and stretched as it likes.
     */
    private static final long AGAIN = 10_000;

    private MailUpload() {}

    /** Uploads what is owed, now or once there is a network. */
    public static void ask(Context context) {
        Context app = context.getApplicationContext();
        if (!(app instanceof Owner)) {
            return;
        }
        context.getSystemService(JobScheduler.class)
                .schedule(
                        new JobInfo.Builder(
                                        JOB,
                                        new ComponentName(context, ((Owner) app).uploadJob()))
                                .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                                .setBackoffCriteria(AGAIN, JobInfo.BACKOFF_POLICY_EXPONENTIAL)
                                .setPersisted(true)
                                .build());
    }

    /** Whether anything waits to be uploaded. */
    public static boolean owed(Context context, SyncPasses passes) {
        return passes.owes(written(context, passes));
    }

    /**
     * Uploads what every account owes, headless; answers whether to try again.
     *
     * <p>Under the sync lock, the caller's to take.
     */
    public static boolean run(Context context, SyncPasses passes) {
        return run(context, passes, null);
    }

    /**
     * Uploads what every account owes, headless; answers whether to try again.
     *
     * <p>Under the sync lock, the caller's to take. Hands {@code notify} (when
     * non-null) each notifying account's new unread inbox mail brought in by a
     * mailbox listing during the upload.
     */
    public static boolean run(
            Context context,
            SyncPasses passes,
            BiConsumer<String, List<MailStore.StoredMessage>> notify) {
        SendNews news = SendNews.of(context);
        Set<String> awaited = awaited(news, passes);
        try {
            return BackgroundCheck.mailPass(
                            context, passes, written(context, passes), false, notify)
                    .again;
        } finally {
            news.waiting(awaited, passes.waiting(), passes.waitingSignIn());
        }
    }

    /**
     * The messages awaited that are queued by now: one queued while the pass
     * runs is the next upload's to hand over.
     */
    private static Set<String> awaited(SendNews news, SyncPasses passes) {
        Set<String> awaited = news.awaited();
        awaited.retainAll(passes.waiting());
        return awaited;
    }

    /**
     * The words saying why an upload leaves an account's outbox as it is, 0
     * when it drains it ({@link #written}).
     */
    public static int held(Context context, MailStore mail, String email) {
        if (!AccountActivation.enabled(context, email)) {
            return R.string.compose_held_off;
        }
        if (FirstSync.owing(context, PimDomain.MAIL).contains(email)) {
            return R.string.compose_held_first;
        }
        boolean ticked =
                MergedFilter.of(context, PimDomain.MAIL).chosen(mail.outbox().outboxOf(email));
        return ticked ? 0 : R.string.compose_held_filter;
    }

    /**
     * What an upload takes, of the accounts on and past their first sync.
     *
     * <p>The filter picks what is shown and pulled, most often the inbox alone:
     * what was saved or sent goes whether its mailbox is ticked or not, an
     * outbox unticked still waiting.
     */
    private static SyncScope written(Context context, SyncPasses passes) {
        Set<String> all = new HashSet<>();
        for (AccountEntry account : passes.accountsFor(PimDomain.MAIL)) {
            all.add(account.email);
        }
        SyncScope ticked = BackgroundCheck.scope(context, PimDomain.MAIL, all);
        return new SyncScope() {
            @Override
            public boolean account(String email) {
                return ticked.account(email);
            }

            @Override
            public boolean collection(String email, String collection) {
                return Outbox.holds(collection)
                        ? ticked.collection(email, collection)
                        : ticked.account(email);
            }
        };
    }
}
