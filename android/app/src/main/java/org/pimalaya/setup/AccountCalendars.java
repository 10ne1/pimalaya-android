package org.pimalaya.setup;

import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.Switch;
import android.widget.TextView;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import org.pimalaya.R;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.calendar.CalendarFacts;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Account;
import org.pimalaya.client.CalendarRights;
import org.pimalaya.pimdir.DefaultCollection;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.sync.CalendarChanges;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.Avatar;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.Switches;

/**
 * An account's calendars in its settings, where the app manages them: each
 * with its switch, its name opening its page, then the row adding one.
 */
final class AccountCalendars {
    private final Host host;
    private final SyncCoordinator sync;
    private final CalendarChanges changes;
    private final SetupShell shell;

    /** Opens a calendar's page, a null id for a new one; the activity's. */
    BiConsumer<String, String> open = (email, calendar) -> {};

    AccountCalendars(
            Host host, SyncPasses.Parts parts, SyncCoordinator sync, SetupShell shell) {
        this.host = host;
        this.sync = sync;
        this.changes = new CalendarChanges(host, sync.passes(), parts);
        this.shell = shell;
    }

    /** Whether the app manages the calendars of an account's server. */
    static boolean managed(AccountEntry account) {
        Account server = account.server(PimDomain.CALENDAR);
        return server != null && server.info().createsCalendars();
    }

    /**
     * Lists the account's calendars again, off the main thread, then runs
     * {@code listed}. Nothing said when it fails: the rows keep what the last
     * listing said.
     */
    void refresh(String email, Runnable listed) {
        if (!sync.online()) {
            return;
        }
        host.background(
                host.interactive,
                () -> {
                    changes.refresh(email);
                    return null;
                },
                done -> listed.run(),
                error -> Log.w("pimalaya", "calendars not listed for the settings", error));
    }

    /** The rows of an account's calendars, {@code changed} once one is set. */
    List<View> rows(String email, Runnable changed) {
        List<PimdirCollections.Stored> own = new ArrayList<>();
        for (PimdirCollections.Stored calendar :
                sync.passes().collectionsOf(PimDomain.CALENDAR)) {
            if (calendar.accountEmail.equals(email)) {
                own.add(calendar);
            }
        }
        PimdirCollections.Stored standard =
                DefaultCollection.of(host, email, PimdirSummary.CALENDAR, own);

        List<View> rows = new ArrayList<>();
        for (PimdirCollections.Stored calendar : own) {
            rows.add(row(calendar, own, calendar == standard, changed));
        }
        View add = host.getLayoutInflater().inflate(R.layout.account_calendar_add, null);
        add.setOnClickListener(view -> open.accept(email, null));
        rows.add(add);
        return rows;
    }

    private View row(
            PimdirCollections.Stored calendar,
            List<PimdirCollections.Stored> own,
            boolean standard,
            Runnable changed) {
        View row = host.getLayoutInflater().inflate(R.layout.account_calendar, null);
        TextView disc = row.findViewById(R.id.account_calendar_disc);
        disc.setText(Avatar.letter(calendar.name));
        Avatar.paint(disc, calendar.id, calendar.color);
        ((TextView) row.findViewById(R.id.account_calendar_name)).setText(calendar.name);

        String said = line(calendar, standard);
        TextView line = row.findViewById(R.id.account_calendar_line);
        line.setText(said);
        line.setVisibility(said.isEmpty() ? View.GONE : View.VISIBLE);

        MergedFilter filter = MergedFilter.of(host, PimDomain.CALENDAR);
        Switch toggle = Switches.of(host);
        toggle.setContentDescription(calendar.name);
        toggle.setChecked(filter.ticked(calendar.accountEmail, calendar.id));
        toggle.setOnCheckedChangeListener(
                (view, checked) -> {
                    set(calendar, own, checked);
                    changed.run();
                });
        ((FrameLayout) row.findViewById(R.id.account_calendar_switch))
                .addView(
                        toggle,
                        new FrameLayout.LayoutParams(
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                                Gravity.CENTER));

        View opens = row.findViewById(R.id.account_calendar_open);
        if (CalendarFacts.rights(host, calendar.id) == null) {
            opens.setBackground(null);
        } else {
            opens.setOnClickListener(
                    view -> open.accept(calendar.accountEmail, calendar.id));
        }
        return row;
    }

    /** What sets a calendar apart from the others, empty for nothing. */
    private String line(PimdirCollections.Stored calendar, boolean standard) {
        if (EventStore.isTaskList(calendar.id)) {
            return host.getString(R.string.tasks_title);
        }
        if (standard) {
            return host.getString(R.string.filter_default);
        }
        CalendarRights rights = CalendarFacts.rights(host, calendar.id);
        if (rights != null && !rights.owned() && rights.owner() != null) {
            return host.getString(R.string.calendar_shared_by, rights.owner());
        }
        if (!calendar.writable) {
            return host.getString(R.string.calendar_read_only);
        }
        if (rights != null && !rights.owned()) {
            return host.getString(R.string.calendar_shared_with_you);
        }
        int people = CalendarFacts.people(host, calendar.id);
        return people > 0
                ? host.getResources()
                        .getQuantityString(R.plurals.calendar_shared_people, people, people)
                : "";
    }

    /** Shows and syncs a calendar, or not, as the agenda's filter does. */
    private void set(
            PimdirCollections.Stored calendar,
            List<PimdirCollections.Stored> own,
            boolean on) {
        List<String> others = new ArrayList<>();
        for (PimdirCollections.Stored other : own) {
            if (!other.id.equals(calendar.id)) {
                others.add(other.id);
            }
        }
        MergedFilter.of(host, PimDomain.CALENDAR)
                .show(calendar.accountEmail, calendar.id, on, others);
        shell.filterChanged();
        if (on) {
            sync.syncCalendars();
        }
    }
}
