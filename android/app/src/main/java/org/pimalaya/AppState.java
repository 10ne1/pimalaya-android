package org.pimalaya;

import org.pimalaya.mail.MessageCompose;

/** What the activity, the background check and the adapters tell each other. */
final class AppState {
    /** Whether the app is on screen, which a background run leaves alone. */
    volatile boolean onScreen;

    /** When a run last synced, for the app to reload what it wrote. */
    volatile long backgroundRan;

    /** Whether a run is syncing, for the app's dock. */
    volatile boolean backgroundRunning;

    /** Called on the run's thread when it ends; the app's, while it lives. */
    volatile Runnable onBackgroundEnd;

    /** When a pass last brought a Contacts-app edit in, for a reload. */
    volatile long contactsIngested;

    /** When a pass last brought a calendar-app edit in, for a reload. */
    volatile long calendarsIngested;

    /** Whether an unsent message's offer was answered since the process started. */
    boolean unsentOffered;

    /**
     * The composer's message on a screen being made anew, nothing typed in it.
     *
     * <p>Here rather than in the saved state, which a long quote could overflow.
     */
    MessageCompose.Prefill untyped;
}
