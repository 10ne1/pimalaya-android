package org.pimalaya.ui;

import android.app.AlertDialog;
import android.content.res.ColorStateList;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import org.pimalaya.R;

/**
 * The actions of an item's page: Save at the end of its top bar, Delete and
 * Field in its bottom one.
 *
 * <p>One for the contact, entry, task and calendar pages, so what greys an
 * action, what holds a save back and what is asked before leaving are said
 * once. A page may name its bottom actions itself ({@link ItemPage#actions}).
 * It draws them again whenever it draws itself.
 */
public final class ItemBar {
    private final Host host;
    private final TextView save;
    private final LinearLayout bar;
    private final ItemPage page;

    /** Whether a save or a delete runs. */
    private boolean busy;

    /** The actions of {@code page}: {@code save}, the rest in {@code bar}. */
    public ItemBar(Host host, TextView save, LinearLayout bar, ItemPage page) {
        this.host = host;
        this.save = save;
        this.bar = bar;
        this.page = page;
        save.setOnClickListener(view -> page.save());
    }

    /** Draws the actions as the page stands; no bar when it has none. */
    public void draw() {
        drawSave();

        SelectionBar.State state = busy ? SelectionBar.State.OFF : SelectionBar.State.ON;
        List<SelectionBar.Action> own = page.actions(state);
        List<SelectionBar.Action> actions = own == null ? shared(state) : own;
        SelectionBar.fill(host, bar, actions);
        bar.setVisibility(actions.isEmpty() ? View.GONE : View.VISIBLE);
    }

    /** Delete then Field, as far as the page takes them. */
    private List<SelectionBar.Action> shared(SelectionBar.State state) {
        List<SelectionBar.Action> actions = new ArrayList<>();
        if (page.deletable()) {
            actions.add(
                    new SelectionBar.Action(
                            R.drawable.ic_delete_bar, R.string.action_delete, state, page::delete));
        }
        if (page.extensible()) {
            actions.add(
                    new SelectionBar.Action(
                            R.drawable.ic_add_entry,
                            R.string.bar_add_field,
                            R.string.contact_add_field,
                            state,
                            page::addField));
        }
        return actions;
    }

    /**
     * Save, greyed while there is nothing to save, and in the error tone while
     * a conflict of the page waits for its answer.
     */
    private void drawSave() {
        boolean held = !busy && !page.settled();
        boolean offered = !busy && !held && page.savable();
        ColorStateList ink =
                ColorStateList.valueOf(host.getColor(held ? R.color.error : R.color.on_accent));

        save.setVisibility(page.writable() ? View.VISIBLE : View.GONE);
        save.setEnabled(offered);
        save.setAlpha(offered || held ? 1f : 0.4f);
        save.setTextColor(ink);
        save.setCompoundDrawableTintList(ink);
        save.setCompoundDrawablesRelativeWithIntrinsicBounds(
                held ? R.drawable.bar_diverged : R.drawable.bar_check, 0, 0, 0);
        save.setBackgroundTintList(
                held ? ColorStateList.valueOf(host.getColor(R.color.error_wash)) : null);
        save.setContentDescription(
                held
                        ? host.getString(R.string.item_save)
                                + ", "
                                + host.getString(R.string.contact_diverged_pending)
                        : null);
    }

    /** Whether a save or a delete runs, during which no action answers. */
    public void busy(boolean busy) {
        this.busy = busy;
        draw();
    }

    /**
     * Runs {@code go}, which leaves the page, asking first when it would lose
     * something. A write under way loses nothing: it goes on.
     */
    public void leave(Runnable go) {
        leave(go, () -> {});
    }

    /** {@link #leave(Runnable)}, {@code stay} run when the page is kept. */
    public void leave(Runnable go, Runnable stay) {
        if (busy || !page.unsaved()) {
            go.run();
            return;
        }
        new AlertDialog.Builder(host)
                .setMessage(page.loss())
                .setPositiveButton(R.string.compose_discard, (dialog, which) -> go.run())
                .setNegativeButton(
                        android.R.string.cancel, (dialog, which) -> dialog.cancel())
                .setOnCancelListener(dialog -> stay.run())
                .show();
    }
}
