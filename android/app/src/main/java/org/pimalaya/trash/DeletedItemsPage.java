package org.pimalaya.trash;

import android.app.AlertDialog;
import android.text.format.DateUtils;
import android.text.format.Formatter;
import android.util.Log;
import android.util.TypedValue;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.Button;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import org.pimalaya.R;
import org.pimalaya.account.LocalBook;
import org.pimalaya.account.PimDomain;
import org.pimalaya.calendar.CalendarStager;
import org.pimalaya.contact.ContactStager;
import org.pimalaya.mail.MailList;
import org.pimalaya.mail.MailStore;
import org.pimalaya.mail.MailSync;
import org.pimalaya.mail.MessageView;
import org.pimalaya.pimdir.DefaultCollection;
import org.pimalaya.pimdir.DeletedItems;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.pimdir.Stager;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Dates;
import org.pimalaya.ui.Faces;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Panels;

import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Deleted items, a section a domain: mail, contacts, calendar.
 *
 * <p>Mail is the trash of every account as its server holds it, newest message
 * first: a tap reads one, restores it or deletes it for good, sent at once or
 * once there is a network. Cards and entries are what the phone kept of them
 * ({@link DeletedItems}), newest deletion first: one with its body stored
 * restores into a picked collection of its kind, its last one preselected; a
 * summary-only row, or one a source still binds, offers nothing. Above, what
 * those hold and a confirmed button freeing it.
 */
public final class DeletedItemsPage {
    /** A section's rows shown at first and added by each "Show more". */
    private static final int SHOWN = 100;

    private final Host host;
    private final SyncPasses.Parts parts;
    private final SyncPasses passes;

    /** The foreground sync, which lists older mail of a trash. */
    private final MailSync sync;

    /** The reader, whose writes a trash row's actions are. */
    private final MessageView messages;

    /** Reloads one domain's list after a restore. */
    private final Consumer<PimDomain> reload;

    /** Opens a message in the reader, which comes back here. */
    private final Consumer<MailStore.StoredMessage> read;

    private final Adapter adapter = new Adapter();

    /**
     * The list's rows: a section's title by its resource, a message, a card or
     * an entry, or what shows more of a section.
     */
    private List<Object> rows = new ArrayList<>();

    /** What the page read last, its sections drawn from it. */
    private Listed listed = new Listed();

    /** How many rows each section shows, by its title. */
    private final Map<Integer, Integer> shown = new HashMap<>();

    /** Whether the page is up, or left for the reader alone. */
    private boolean open;

    /** The deleted items as one read of the store found them. */
    private static final class Listed {
        List<MailStore.StoredMessage> mail = new ArrayList<>();

        /** Whether the store holds more of the trash than {@link #mail}. */
        boolean more;

        /** The trashes whose servers hold older mail. */
        List<MailList.Step> steps = new ArrayList<>();

        /** The cards and entries kept, newest deletion first. */
        List<DeletedItems.Row> kept = new ArrayList<>();

        /** What {@link #kept} weighs. */
        long bytes;
    }

    /** The row showing more of a section. */
    private static final class More {
        final int section;

        More(int section) {
            this.section = section;
        }
    }

    /** The screen the page was raised over, restored on the way out. */
    private int cameFrom = Panels.MAIL;

    /** Builds the deleted items page. */
    public DeletedItemsPage(
            Host host,
            SyncPasses.Parts parts,
            SyncPasses passes,
            MailSync sync,
            MessageView messages,
            Consumer<PimDomain> reload,
            Consumer<MailStore.StoredMessage> read) {
        this.host = host;
        this.parts = parts;
        this.passes = passes;
        this.sync = sync;
        this.messages = messages;
        this.reload = reload;
        this.read = read;
    }

    /** Wires the page's buttons and list. */
    public void setUp() {
        host.findViewById(R.id.deleted_back).setOnClickListener(view -> leave());
        host.findViewById(R.id.deleted_free).setOnClickListener(view -> confirmFree());
        ListView list = host.findViewById(R.id.deleted_list);
        list.setAdapter(adapter);
        list.setOnItemClickListener(
                (parent, view, position, id) -> {
                    Object row = rows.get(position);
                    if (row instanceof More) {
                        more(((More) row).section);
                    } else if (row instanceof MailStore.StoredMessage) {
                        choose((MailStore.StoredMessage) row);
                    } else if (row instanceof DeletedItems.Row) {
                        restore((DeletedItems.Row) row);
                    }
                });
    }

    /** Shows more of a section, older mail listed once the store has none. */
    private void more(int section) {
        if (section == R.string.domain_mail && !listed.more) {
            if (sync.syncHeld()) {
                host.toast(host.getString(R.string.sync_busy));
                return;
            }
            if (!sync.loadMore(listed.steps)) {
                return;
            }
            host.findViewById(R.id.deleted_progress).setVisibility(View.VISIBLE);
        }
        shown.put(section, shownOf(section) + SHOWN);
        if (section != R.string.domain_mail) {
            render();
        } else if (listed.more) {
            load();
        }
    }

    /** Offers what a message in the trash can be: read, restored, or gone. */
    private void choose(MailStore.StoredMessage message) {
        CharSequence[] actions = {
            host.getString(R.string.deleted_read),
            host.getString(R.string.deleted_restore),
            host.getString(R.string.deleted_forever)
        };
        new AlertDialog.Builder(host)
                .setTitle(subject(message))
                .setItems(
                        actions,
                        (dialog, which) -> {
                            if (which == 0) {
                                host.closeOverlay(Panels.DELETED);
                                open = false;
                                read.accept(message);
                            } else if (which == 1) {
                                messages.restore(message, this::load);
                            } else {
                                messages.confirmDelete(List.of(message), this::load);
                            }
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    private String subject(MailStore.StoredMessage message) {
        return message.subject.isEmpty()
                ? host.getString(R.string.message_no_subject)
                : message.subject;
    }

    /** Opens the page over the drawer. */
    public void open() {
        cameFrom = host.screen;
        listed = new Listed();
        shown.clear();
        open = true;
        render();
        host.openOverlay(Panels.DELETED);
        load();
    }

    /** Closes the page onto the drawer it was opened over. */
    public void leave() {
        open = false;
        host.closeOverlay(Panels.DELETED);
        host.screen = cameFrom;
        host.applyChrome(cameFrom);
    }

    /** Reads the page again, when it is up: a sync or a write went by. */
    public void refresh() {
        if (open) {
            load();
        }
    }

    private DeletedItems store() {
        return new DeletedItems(parts.pimdir(), host);
    }

    /** Reads the deleted items off the main thread, then renders them. */
    private void load() {
        host.findViewById(R.id.deleted_progress).setVisibility(View.VISIBLE);
        host.findViewById(R.id.deleted_empty).setVisibility(View.GONE);
        int limit = shownOf(R.string.domain_mail);
        host.io.execute(
                () -> {
                    Listed read = new Listed();
                    try {
                        read.mail = parts.mail().trashed(limit + 1);
                        read.more = read.mail.size() > limit;
                        if (read.more) {
                            read.mail.remove(limit);
                        }
                        read.steps = parts.mail().trashSteps();
                        DeletedItems store = store();
                        read.kept = store.list();
                        read.bytes = store.retainedBytes();
                    } catch (Exception error) {
                        Log.w("pimalaya", "deleted items unreadable", error);
                    }
                    host.postAlive(
                            () -> {
                                listed = read;
                                host.findViewById(R.id.deleted_progress).setVisibility(View.GONE);
                                render();
                                host.findViewById(R.id.deleted_empty)
                                        .setVisibility(rows.isEmpty() ? View.VISIBLE : View.GONE);
                            });
                });
    }

    private int shownOf(int section) {
        return shown.getOrDefault(section, SHOWN);
    }

    /** Draws the sections holding something, and what a purge would free. */
    private void render() {
        rows = new ArrayList<>();
        if (!listed.mail.isEmpty()) {
            rows.add(R.string.domain_mail);
            rows.addAll(listed.mail);
        }
        if (listed.more || (!listed.steps.isEmpty() && sync.mailAllowed())) {
            if (rows.isEmpty()) {
                rows.add(R.string.domain_mail);
            }
            rows.add(new More(R.string.domain_mail));
        }
        section(R.string.domain_contacts, PimdirSummary.CONTACT);
        section(R.string.domain_calendar, PimdirSummary.CALENDAR);
        adapter.notifyDataSetChanged();

        host.findViewById(R.id.deleted_kept)
                .setVisibility(listed.kept.isEmpty() ? View.GONE : View.VISIBLE);
        ((TextView) host.findViewById(R.id.deleted_summary))
                .setText(
                        host.getResources()
                                .getQuantityString(
                                        R.plurals.deleted_summary,
                                        listed.kept.size(),
                                        listed.kept.size(),
                                        Formatter.formatShortFileSize(host, listed.bytes)));
        boolean retained = false;
        for (DeletedItems.Row row : listed.kept) {
            retained |= !row.waiting();
        }
        Button free = host.findViewById(R.id.deleted_free);
        // NOTE: the figure on the button too, so what a purge gives back is
        // read where it is asked for, not on the line beside it alone.
        free.setText(
                listed.bytes > 0
                        ? host.getString(
                                R.string.deleted_free_amount,
                                Formatter.formatShortFileSize(host, listed.bytes))
                        : host.getString(R.string.deleted_free));
        free.setEnabled(retained);
        free.setAlpha(retained ? 1f : 0.5f);
    }

    /** Adds one kind's section of what the phone kept, none when empty. */
    private void section(int title, String kind) {
        List<DeletedItems.Row> own = new ArrayList<>();
        for (DeletedItems.Row row : listed.kept) {
            if (kind.equals(row.kind)) {
                own.add(row);
            }
        }
        if (own.isEmpty()) {
            return;
        }
        rows.add(title);
        int visible = Math.min(shownOf(title), own.size());
        rows.addAll(own.subList(0, visible));
        if (visible < own.size()) {
            rows.add(new More(title));
        }
    }

    /**
     * Asks where to put the row back and stages it there.
     *
     * <p>Among its account's writable collections of its kind, the last one
     * preselected, else the account's default.
     */
    private void restore(DeletedItems.Row row) {
        if (row.waiting()) {
            return;
        }
        if (!row.stored()) {
            host.toast(host.getString(R.string.deleted_not_stored));
            return;
        }

        List<PimdirCollections.Stored> own = new ArrayList<>();
        for (PimdirCollections.Stored collection : candidates(row.kind)) {
            if (collection.accountEmail.equals(row.collection.accountEmail)
                    && collection.writable) {
                own.add(collection);
            }
        }
        if (own.isEmpty()) {
            host.toast(host.getString(R.string.deleted_nowhere));
            return;
        }

        int preselected = -1;
        for (int index = 0; index < own.size(); index++) {
            if (own.get(index).id.equals(row.collection.id)) {
                preselected = index;
            }
        }
        if (preselected < 0) {
            PimdirCollections.Stored fallback =
                    DefaultCollection.of(host, row.collection.accountEmail, row.kind, own);
            preselected = fallback == null ? -1 : own.indexOf(fallback);
        }
        if (preselected < 0) {
            preselected = 0;
        }

        CharSequence[] labels = new CharSequence[own.size()];
        for (int index = 0; index < labels.length; index++) {
            labels[index] = host.ui.twoLine(own.get(index).name, accountLabel(row));
        }
        int[] picked = {preselected};
        new AlertDialog.Builder(host)
                .setTitle(R.string.deleted_restore_title)
                .setSingleChoiceItems(labels, preselected, (dialog, which) -> picked[0] = which)
                .setPositiveButton(
                        R.string.deleted_restore,
                        (dialog, which) -> stage(row, own.get(picked[0]).id))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The collections of a kind a restore may target. */
    private List<PimdirCollections.Stored> candidates(String kind) {
        return passes.collectionsOf(
                PimdirSummary.CONTACT.equals(kind) ? PimDomain.CONTACTS : PimDomain.CALENDAR);
    }

    private void stage(DeletedItems.Row row, String target) {
        String email = row.collection.accountEmail;
        host.io.execute(
                () -> {
                    Exception failure = null;
                    DeletedItems.Refusal refusal = null;
                    try {
                        Stager engine =
                                PimdirSummary.CONTACT.equals(row.kind)
                                        ? new ContactStager(parts.pimdir(), parts.clients())
                                        : new CalendarStager(parts.pimdir(), parts.clients());
                        store().restore(engine, row, target);
                    } catch (DeletedItems.RefusedException refused) {
                        refusal = refused.refusal;
                    } catch (Exception error) {
                        Log.w("pimalaya", "restore failed: " + row.linkId, error);
                        failure = error;
                    }

                    Exception outcome = failure;
                    DeletedItems.Refusal refused = refusal;
                    host.postAlive(
                            () -> {
                                if (outcome != null) {
                                    host.showError(outcome, R.string.deleted_restore_failed);
                                    return;
                                }
                                if (refused != null) {
                                    host.toast(host.getString(refusalText(refused)));
                                    return;
                                }
                                host.toast(host.getString(R.string.deleted_restored));
                                reload.accept(PimDomain.CONTACTS);
                                reload.accept(PimDomain.CALENDAR);
                            });
                });
    }

    private static int refusalText(DeletedItems.Refusal refusal) {
        switch (refusal) {
            case NOT_STORED:
                return R.string.deleted_not_stored;
            case PRESENT:
                return R.string.deleted_present;
            default:
                return R.string.deleted_waiting;
        }
    }

    private void confirmFree() {
        long bytes = listed.bytes;
        new AlertDialog.Builder(host)
                .setMessage(
                        host.getString(
                                R.string.deleted_free_confirm,
                                Formatter.formatShortFileSize(host, bytes)))
                .setPositiveButton(R.string.deleted_free, (dialog, which) -> free(bytes))
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** Purges every card and entry kept, then what nothing references. */
    private void free(long bytes) {
        host.findViewById(R.id.deleted_progress).setVisibility(View.VISIBLE);
        String cutoff = DeletedItems.stamp(new Date());
        host.io.execute(
                () -> {
                    Exception failure = null;
                    try {
                        synchronized (parts.pimdir().locks().store) {
                            store().purgeBefore(cutoff);
                        }
                    } catch (Exception error) {
                        Log.w("pimalaya", "purge failed", error);
                        failure = error;
                    }
                    Exception outcome = failure;
                    host.postAlive(
                            () -> {
                                if (outcome != null) {
                                    host.showError(outcome, R.string.deleted_free_failed);
                                } else {
                                    host.toast(
                                            host.getString(
                                                    R.string.deleted_freed,
                                                    Formatter.formatShortFileSize(host, bytes)));
                                }
                                load();
                            });
                });
    }

    private String accountLabel(DeletedItems.Row row) {
        return LocalBook.is(row.collection.accountEmail)
                ? host.getString(R.string.local_book)
                : row.collection.accountEmail;
    }

    private String title(DeletedItems.Row row) {
        if (!row.title.isEmpty()) {
            return row.title;
        }
        return host.getString(
                PimdirSummary.CONTACT.equals(row.kind)
                        ? R.string.deleted_unnamed
                        : R.string.event_untitled);
    }

    /** The summary's second line: who, and when for an entry. */
    private String facts(DeletedItems.Row row) {
        List<String> parts = new ArrayList<>();
        if (!row.who.isEmpty()) {
            parts.add(row.who);
        }
        String when = when(row);
        if (!when.isEmpty()) {
            parts.add(when);
        }
        return String.join(" · ", parts);
    }

    private String when(DeletedItems.Row row) {
        if (row.when.isEmpty()) {
            return "";
        }
        // NOTE: an iCalendar DTSTART, a date or a date-time, read for its day.
        if (row.when.length() >= 8 && row.when.substring(0, 8).matches("\\d{8}")) {
            long stamp =
                    PimdirSummary.stampOf(PimdirSummary.calendarSortKey(row.when.substring(0, 8)));
            return stamp == 0
                    ? row.when
                    : DateUtils.formatDateTime(
                            host,
                            stamp,
                            DateUtils.FORMAT_SHOW_DATE
                                    | DateUtils.FORMAT_ABBREV_MONTH
                                    | DateUtils.FORMAT_UTC);
        }
        return row.when;
    }

    private String where(DeletedItems.Row row) {
        return accountLabel(row) + " · " + row.collection.name;
    }

    /** A message's second line: its sender and its date. */
    private String facts(MailStore.StoredMessage message) {
        String from = message.fromName.isEmpty() ? message.fromAddress : message.fromName;
        return message.stamp > 0 ? from + " · " + Dates.dateTime(host, message.stamp) : from;
    }

    private String status(DeletedItems.Row row) {
        if (row.waiting()) {
            return host.getString(R.string.deleted_waiting);
        }
        String deleted =
                row.retainedAt == 0
                        ? ""
                        : host.getString(R.string.deleted_at, Dates.dateTime(host, row.retainedAt));
        if (row.stored()) {
            return deleted;
        }
        String missing = host.getString(R.string.deleted_not_stored);
        return deleted.isEmpty() ? missing : deleted + " · " + missing;
    }

    /** The sections' rows, each under its title. */
    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return rows.size();
        }

        @Override
        public Object getItem(int position) {
            return rows.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public int getViewTypeCount() {
            return 3;
        }

        @Override
        public int getItemViewType(int position) {
            Object row = rows.get(position);
            return row instanceof More ? 1 : row instanceof Integer ? 2 : 0;
        }

        @Override
        public boolean areAllItemsEnabled() {
            return false;
        }

        @Override
        public boolean isEnabled(int position) {
            Object row = rows.get(position);
            return !(row instanceof Integer)
                    && !(row instanceof DeletedItems.Row && ((DeletedItems.Row) row).waiting());
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            Object item = rows.get(position);
            if (item instanceof More) {
                TextView more =
                        convertView instanceof TextView ? (TextView) convertView : line(15, true);
                more.setText(R.string.deleted_more);
                more.setTextColor(host.getColor(R.color.accent_ink));
                more.setPadding(host.dp(16), host.dp(16), host.dp(16), host.dp(16));
                return more;
            }
            if (item instanceof Integer) {
                TextView title =
                        (TextView)
                                (convertView != null
                                        ? convertView
                                        : LayoutInflater.from(host)
                                                .inflate(R.layout.item_section, parent, false));
                title.setText((Integer) item);
                return title;
            }

            LinearLayout view =
                    convertView instanceof LinearLayout ? (LinearLayout) convertView : rowView();
            if (item instanceof MailStore.StoredMessage) {
                MailStore.StoredMessage message = (MailStore.StoredMessage) item;
                draw(view, subject(message), facts(message), message.accountEmail, null, false);
            } else {
                DeletedItems.Row row = (DeletedItems.Row) item;
                draw(view, title(row), facts(row), where(row), status(row), row.waiting());
            }
            return view;
        }

        /** Fills a row's lines, an empty second one and a null last one hidden. */
        private void draw(
                LinearLayout view,
                String title,
                String facts,
                String where,
                String status,
                boolean waiting) {
            ((TextView) view.getChildAt(0)).setText(title);
            TextView second = (TextView) view.getChildAt(1);
            second.setText(facts);
            second.setVisibility(facts.isEmpty() ? View.GONE : View.VISIBLE);
            ((TextView) view.getChildAt(2)).setText(where);
            TextView state = (TextView) view.getChildAt(3);
            state.setText(status);
            state.setVisibility(status == null ? View.GONE : View.VISIBLE);
            state.setTextColor(host.getColor(waiting ? R.color.accent_ink : R.color.ink_secondary));
            // NOTE: what waits for the server is no longer the phone's to act
            // on, so its name steps back.
            ((TextView) view.getChildAt(0)).setTextColor(Faces.ink(host, waiting));
        }

        private LinearLayout rowView() {
            LinearLayout view = new LinearLayout(host);
            view.setOrientation(LinearLayout.VERTICAL);
            view.setPadding(host.dp(16), host.dp(10), host.dp(16), host.dp(10));
            view.addView(line(16, true));
            view.addView(line(14, false));
            view.addView(line(13, false));
            view.addView(line(13, false));
            return view;
        }

        private TextView line(int sp, boolean primary) {
            TextView line = new TextView(host);
            line.setTextSize(TypedValue.COMPLEX_UNIT_SP, sp);
            line.setTextColor(
                    host.resolveColor(
                            primary
                                    ? android.R.attr.textColorPrimary
                                    : android.R.attr.textColorSecondary));
            line.setSingleLine(true);
            line.setEllipsize(android.text.TextUtils.TruncateAt.END);
            return line;
        }
    }
}
