package org.pimalaya;

import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArraySet;
import org.pimalaya.mail.Incoming;
import org.pimalaya.mail.MessageCompose;

/** What the activity, the background check and the adapters tell each other. */
final class AppState {
    /** Whether the app is on screen, which a background run leaves alone. */
    volatile boolean onScreen;

    /** When a run last synced, for the app to reload what it wrote. */
    volatile long backgroundRan;

    /** Whether a run is syncing, for the app's dock. */
    volatile boolean backgroundRunning;

    /** Called on the run's thread when it ends; each live screen's. */
    final Set<Runnable> onBackgroundEnd = new CopyOnWriteArraySet<>();

    /** Whether what was just written is being uploaded ({@link UploadJob}). */
    volatile boolean uploading;

    /** Called on the upload's thread when it ends; each live screen's. */
    final Set<Runnable> onUploadEnd = new CopyOnWriteArraySet<>();

    /** When a pass last brought a Contacts-app edit in, for a reload. */
    volatile long contactsIngested;

    /** When a pass last brought a calendar-app edit in, for a reload. */
    volatile long calendarsIngested;

    /**
     * The composer's message on a screen being made anew, nothing typed in it.
     *
     * <p>Here rather than in the saved state, which a long quote could overflow.
     */
    MessageCompose.Prefill untyped;

    /**
     * What another app handed over and no screen took yet, null for nothing;
     * a later one takes its place. On the main thread.
     */
    Incoming incoming;

    /** Live screens whose composer is open on a message, on the main thread. */
    final Set<MainActivity> writers = new HashSet<>();
}
