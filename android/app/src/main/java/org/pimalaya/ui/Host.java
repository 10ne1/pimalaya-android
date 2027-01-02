package org.pimalaya.ui;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Handler;
import android.os.Looper;
import android.widget.Toast;
import java.util.concurrent.Executor;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.pimalaya.R;

/**
 * The activity the shared widgets draw in: executors, theme and dialogs.
 *
 * <p>Also the chrome a list's scroll drives.
 */
public abstract class Host extends Activity {
    /** The single-thread io executor. */
    public final ExecutorService io =
            Executors.newSingleThreadExecutor(task -> new Thread(task, "pimalaya-io"));

    /** The main thread's handler. */
    public final Handler main = new Handler(Looper.getMainLooper());
    /** The theme and density helpers. */
    public final Ui ui = new Ui(this);

    /**
     * The executor of what someone waits on, such as a message being opened.
     *
     * <p>Never queued behind the background fill or body download on
     * {@link #io}. Its store writes take {@code Locks.store}, the store keeping
     * one writer.
     */
    public final ExecutorService interactive =
            Executors.newSingleThreadExecutor(task -> new Thread(task, "pimalaya-interactive"));

    /** The screen currently shown: a flipper panel, or an overlay. */
    public int screen;

    /**
     * Fades the account page's title in or out of its bar as its large one
     * leaves or returns; a list's bar has none.
     */
    public abstract void showBarTitle(boolean shown);

    /** The large title heading one list. */
    public abstract ListHeader headerOf(int panel);

    /** Whether the sync dock shows over a list, its add button away meanwhile. */
    public boolean dockShown;

    /**
     * Brings the bar's add button in line with its list: greyed out while
     * the list's filters or the sync dock show, else in use.
     */
    public abstract void refreshAdd();

    /** The name of a list domain's panel, a string resource. */
    public abstract int titleOf(int panel);

    /** Shows a screen in place of the current one, at once. */
    public abstract void show(int panel);

    /** Raises a whole-frame overlay over the current screen. */
    public abstract void openOverlay(int panel);

    /** Fades an overlay back out, then hides it. */
    public abstract void closeOverlay(int panel);

    /** Configures the persistent app bar for a screen. */
    public abstract void applyChrome(int panel);

    /** Dismisses the soft keyboard, e.g. when leaving the edit form. */
    public abstract void hideKeyboard();

    /**
     * Runs {@code go}, which leaves the screen, an item's page with changes
     * on it asking first ({@link ItemBar#leave}).
     */
    public abstract void leavePage(Runnable go);

    /** Raises the soft keyboard for the focused field. */
    public abstract void showKeyboard();

    /** Enables or disables a setup step's button, dimming it. */
    public abstract void setFabEnabled(int id, boolean enabled);

    /** Toggles a setup step's button between its label and its loader. */
    public abstract void setAuthLoading(int buttonId, int progressId, boolean loading);

    /** Retitles the bar, for a page whose own edits change its title. */
    public abstract void updateBarTitle(String title);

    /** A list's add button, inert while the list works (import, export). */
    public abstract void setListBusy(boolean busy);

    /** The composer's buttons, inert while the message is written out. */
    public abstract void setSending(boolean sending);

    /** The mail item's unread count, hidden at zero. */
    public abstract void showMailBadge(int unread);

    /** Rebuilds the drawer's account cards. */
    public abstract void reloadHome();

    /**
     * What is written on the accent, in either theme: a deep plum of its hue,
     * never white.
     */
    public int accentContrast() {
        return getColor(org.pimalaya.R.color.on_accent);
    }

    /** Resolves a theme colour attribute to an ARGB int. */
    public int resolveColor(int attr) {
        return ui.resolveColor(attr);
    }

    /** An error's message, or the {@code fallback} string when it has none. */
    public String message(Exception error, int fallback) {
        String message = error.getMessage();
        return message == null || message.isEmpty() ? getString(fallback) : message;
    }

    /** Shows a long toast. */
    public void toast(String message) {
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    /**
     * Posts a UI continuation that only runs while the activity is alive.
     *
     * <p>Sync outcomes from the io executor land here; one arriving after a
     * rotation or finish would raise dialogs on a dead window
     * (BadTokenException).
     */
    public void postAlive(Runnable action) {
        main.post(
                () -> {
                    if (!isDestroyed()) {
                        action.run();
                    }
                });
    }

    /**
     * Runs work on {@code on}, handing its outcome back on the main thread.
     *
     * <p>{@code done} gets the value, {@code failed} the failure, both dropped
     * once the activity is destroyed ({@link Background}).
     */
    public <T> void background(
            Executor on,
            Background.Work<T> work,
            Consumer<T> done,
            Consumer<Exception> failed) {
        Background.run(this, on, work, done, failed);
    }

    /**
     * Shows an error in a dismissible dialog rather than a toast.
     *
     * <p>The full message (often a long server body) stays and scrolls until
     * acknowledged, {@link #onErrorRead} told then.
     */
    public void showError(Exception error, int fallback) {
        errorShown =
                new AlertDialog.Builder(this, org.pimalaya.R.style.AppNotice)
                        .setTitle(R.string.error_title)
                        .setMessage(message(error, fallback))
                        .setPositiveButton(android.R.string.ok, null)
                        .setOnDismissListener(dialog -> main.post(onErrorRead))
                        .show();
    }

    /** Whether an error is still up, to be read before anything covers it. */
    public boolean isShowingError() {
        return errorShown != null && errorShown.isShowing();
    }

    /** The last error shown; null for none. */
    private AlertDialog errorShown;

    /** Told once an error was acknowledged. */
    protected Runnable onErrorRead = () -> {};

    /** Converts dp to pixels. */
    public int dp(int value) {
        return ui.dp(value);
    }
}
