package org.pimalaya.ui;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;
import org.pimalaya.R;

/**
 * A grouped list's layout: rows split into sections under their labels.
 *
 * <p>It flattens rows into adapter positions, a header opening each section.
 * Sections open where the label changes, so the caller sorts.
 */
public final class CardSections<T> {
    /** A header's label at its position, null at a row's. */
    private final List<String> headers = new ArrayList<>();

    /** A row at its position, null at a header's. */
    private final List<T> rows = new ArrayList<>();

    /** The title of the group a header opens, null where it opens none. */
    private final List<CharSequence> groups = new ArrayList<>();

    /** The layout of a header opening no group. */
    private final int label;

    /** The layout of a list, its rows edge to edge under close labels. */
    public CardSections() {
        this(R.layout.item_section);
    }

    /** The same, its headers drawn as {@code label}. */
    public CardSections(int label) {
        this.label = label;
    }

    /** Lays the rows out under their sections. */
    public void fill(List<T> items, Function<T, String> sectionOf) {
        fill(items, sectionOf, item -> null, key -> null);
    }

    /**
     * Lays the rows out under their sections, the sections under groups.
     *
     * <p>A section opens a group, titled {@code titleOf} its key, where its
     * first row's {@code groupOf} differs from the section's before it; a
     * null key is the group already on screen, so it opens none.
     */
    public void fill(
            List<T> items,
            Function<T, String> sectionOf,
            Function<T, String> groupOf,
            Function<String, CharSequence> titleOf) {
        headers.clear();
        rows.clear();
        groups.clear();

        String current = null;
        String group = null;
        for (T item : items) {
            String section = sectionOf.apply(item);
            if (!section.equals(current)) {
                current = section;
                String key = groupOf.apply(item);
                boolean opens = key != null && !key.equals(group);
                group = key;
                headers.add(section);
                rows.add(null);
                groups.add(opens ? titleOf.apply(key) : null);
            }

            headers.add(null);
            rows.add(item);
            groups.add(null);
        }
    }

    /** The number of positions, headers included. */
    public int size() {
        return rows.size();
    }

    /** Whether a position is a section's header. */
    public boolean isHeader(int position) {
        return headers.get(position) != null;
    }

    /** Whether a position is a header opening a group. */
    public boolean opensGroup(int position) {
        return groups.get(position) != null;
    }

    /** The header label at a position, null for a row. */
    public String header(int position) {
        return headers.get(position);
    }

    /** The row at a position, null at a header. */
    public T row(int position) {
        return position >= 0 && position < rows.size() ? rows.get(position) : null;
    }

    /** Where a section opens, or -1 when no row falls in it. */
    int positionOf(String section) {
        return headers.indexOf(section);
    }

    /**
     * A header's view, recycled when it can be; one opening a group carries
     * the group's title over its label.
     */
    public View headerView(int position, View recycled, ViewGroup parent) {
        CharSequence group = groups.get(position);
        View view = recycled;
        if (view == null) {
            view =
                    LayoutInflater.from(parent.getContext())
                            .inflate(
                                    group != null ? R.layout.item_section_group : label,
                                    parent,
                                    false);
        }
        if (group != null) {
            ((TextView) view.findViewById(R.id.group_title)).setText(group);
        }
        ((TextView) view.findViewById(R.id.section_label)).setText(headers.get(position));
        return view;
    }

    /** Whether a row is the first of its section, which no hairline tops. */
    public boolean opensSection(int position) {
        return position > 0 && isHeader(position - 1);
    }
}
