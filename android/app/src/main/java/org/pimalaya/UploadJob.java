package org.pimalaya;

import android.app.job.JobParameters;
import android.app.job.JobService;
import android.util.Log;
import org.pimalaya.client.Transport;
import org.pimalaya.sync.MailUpload;
import org.pimalaya.sync.SyncPasses;

/**
 * The upload of what was just written ({@link MailUpload}).
 *
 * <p>Runs with the app on screen too, unlike {@link BackgroundJob}: it shows
 * no dock and says no failure, what did not go staying listed as it was. One
 * finding a sync under way waits for its end. When off screen, new inbox mail
 * listed beside a restore or an erase notifies as {@link BackgroundJob} does.
 */
public class UploadJob extends JobService {
    /** How long a run waits for the sync under way before it comes back. */
    private static final long PATIENCE = 2 * 60 * 1000L;

    /** Whether this job's run holds the sync, so a stop cuts its waits alone. */
    private volatile boolean uploading;

    @Override
    public boolean onStartJob(JobParameters params) {
        new Thread(
                        () -> {
                            boolean again = false;
                            try {
                                again = run();
                            } catch (Exception error) {
                                Log.w("pimalaya", "mail upload failed", error);
                            } finally {
                                jobFinished(params, again);
                            }
                        },
                        "mail-upload")
                .start();
        return true;
    }

    @Override
    public boolean onStopJob(JobParameters params) {
        if (uploading) {
            Transport.stopWaits();
        }
        return true;
    }

    /** One upload; answers whether to try again. */
    boolean run() {
        return run(BackgroundJob.passes(this));
    }

    /** One upload over {@code passes}; answers whether to try again. */
    boolean run(SyncPasses passes) {
        App app = App.of(this);
        if (app.storeRefused()) {
            return false;
        }
        if (!MailUpload.owed(this, passes)) {
            return false;
        }
        if (!app.pimdir().locks().takeSync(PATIENCE)) {
            return true;
        }
        app.state.uploading = true;
        Transport.allowWaits();
        uploading = true;
        try {
            return MailUpload.run(
                    this,
                    passes,
                    app.state.onScreen
                            ? null
                            : (email, arrived) -> {
                                if (!app.state.onScreen) {
                                    BackgroundJob.notify(this, email, arrived);
                                }
                            });
        } finally {
            uploading = false;
            Transport.allowWaits();
            app.state.uploading = false;
            if (!app.state.onScreen) {
                app.state.backgroundRan = System.currentTimeMillis();
            }
            app.pimdir().locks().releaseSync();
            for (Runnable ended : app.state.onUploadEnd) {
                ended.run();
            }
        }
    }
}
