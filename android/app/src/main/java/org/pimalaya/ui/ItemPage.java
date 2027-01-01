package org.pimalaya.ui;

import java.util.List;
import org.pimalaya.R;

/** The page of one contact, entry, task or calendar, as its bars read it. */
public interface ItemPage {
    /** Whether the item can be deleted, which one being created cannot. */
    boolean deletable();

    /** Whether anything can be added to the item. */
    boolean extensible();

    /** Whether the item can be written at all. */
    boolean writable();

    /** Whether every conflict the page shows has its answer. */
    boolean settled();

    /** Whether a save would write anything. */
    boolean savable();

    /** Whether leaving the page would lose anything. */
    boolean unsaved();

    /** What the page asks before losing it. */
    default int loss() {
        return R.string.item_discard_confirm;
    }

    /**
     * The page's own bottom actions, standing as {@code state}, in the place
     * of Delete and Field; null for those two.
     */
    default List<SelectionBar.Action> actions(SelectionBar.State state) {
        return null;
    }

    /** Asks, then deletes the item. */
    void delete();

    /** Offers every field the item can still take. */
    void addField();

    /** Saves the item. */
    void save();
}
