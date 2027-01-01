package org.pimalaya.ui;

/**
 * What an item page asks of the Linked card; {@code E} names the item.
 *
 * <p>The card in the page's own sections, or in a dialog of its own.
 */
public interface Linked<E> {
    /** Adds the Linked card to a page; {@code refresh} redraws the page. */
    void section(Sections sections, E self, Runnable refresh);

    /** Asks what to link the item to; {@code refresh} redraws the page. */
    void pick(E self, Runnable refresh);

    /** Linking the item, as the page's Add field offers it. */
    default FieldChooser.Choice choice(E self, Runnable refresh) {
        return new FieldChooser.Choice(
                org.pimalaya.R.drawable.ic_link_add,
                org.pimalaya.R.string.linked_link_to,
                () -> pick(self, refresh));
    }

    /**
     * The Linked card in a dialog titled by the item; {@code closed} on close.
     */
    void dialog(E self, String title, Runnable closed);
}
