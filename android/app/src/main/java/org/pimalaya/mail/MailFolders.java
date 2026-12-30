package org.pimalaya.mail;

import android.content.Context;
import android.content.res.ColorStateList;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.pimalaya.R;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.ui.Faces;
import org.pimalaya.ui.Host;

/**
 * The mailboxes the drawer lists under each account, one tap opening each.
 *
 * <p>Those the account's settings sync and no other; the outbox, which syncs
 * nothing, is left to the filter.
 */
public final class MailFolders {
    /** The roles listed ahead of the other mailboxes, in this order. */
    private static final List<String> FIRST = Arrays.asList("inbox", "drafts", "sent", "archive");

    /** The roles listed after every other mailbox, in this order. */
    private static final List<String> LAST = Arrays.asList("junk", "trash");

    /** One mailbox as the drawer lists it. */
    static final class Folder {
        final String email;
        final String id;
        final String label;
        final String role;

        /** What {@link #count} counts. */
        final MailCounts.Kind kind;

        /** The count its row carries, 0 for none. */
        final long count;

        Folder(
                String email,
                String id,
                String label,
                String role,
                MailCounts.Kind kind,
                long count) {
            this.email = email;
            this.id = id;
            this.label = label;
            this.role = role;
            this.kind = kind;
            this.count = count;
        }

        @Override
        public boolean equals(Object other) {
            if (!(other instanceof Folder)) {
                return false;
            }
            Folder folder = (Folder) other;
            return email.equals(folder.email)
                    && id.equals(folder.id)
                    && label.equals(folder.label)
                    && Objects.equals(role, folder.role)
                    && kind == folder.kind
                    && count == folder.count;
        }

        @Override
        public int hashCode() {
            return Objects.hash(email, id, label, role, kind, count);
        }
    }

    private MailFolders() {}

    /** Every synced mailbox of the accounts {@code edges} names, in order. */
    static List<Folder> of(
            Context context, MailStore store, MergedFilter synced, List<MailStore.Edge> edges) {
        List<String> emails = new ArrayList<>();
        for (MailStore.Edge edge : edges) {
            if (!emails.contains(edge.accountEmail)) {
                emails.add(edge.accountEmail);
            }
        }
        List<Folder> folders = new ArrayList<>();
        for (PimdirCollections.Stored mailbox : listed(store, emails, synced::accepts)) {
            MailCounts.Kind kind = MailCounts.of(context, mailbox);
            folders.add(
                    new Folder(
                            mailbox.accountEmail,
                            mailbox.id,
                            store.mailboxLabel(mailbox),
                            mailbox.role,
                            kind,
                            countOf(context, store, mailbox.id, kind, edges)));
        }
        return folders;
    }

    /**
     * The mailboxes of {@code emails} that {@code synced} takes, by account
     * and id, in the drawer's order, the outbox left out.
     */
    public static List<PimdirCollections.Stored> listed(
            MailStore store, List<String> emails, BiPredicate<String, String> synced) {
        List<PimdirCollections.Stored> mailboxes = new ArrayList<>();
        for (PimdirCollections.Stored mailbox : store.loadMailboxes(emails)) {
            if (!Outbox.holds(mailbox.id) && synced.test(mailbox.accountEmail, mailbox.id)) {
                mailboxes.add(mailbox);
            }
        }
        mailboxes.sort(
                Comparator.comparingInt((PimdirCollections.Stored mailbox) -> rank(mailbox.role))
                        .thenComparing(store::mailboxLabel, String.CASE_INSENSITIVE_ORDER));
        return mailboxes;
    }

    /**
     * The count of one kind a mailbox carries.
     *
     * <p>Unread, of the messages it lists when opened, down to its floor. All,
     * of those it holds on its server too: the phone's own once it lists the
     * mailbox whole, what is written or removed here counted at once, else the
     * server's last total, never under what the phone holds.
     */
    private static long countOf(
            Context context,
            MailStore store,
            String id,
            MailCounts.Kind kind,
            List<MailStore.Edge> edges) {
        if (kind == MailCounts.Kind.NONE) {
            return 0;
        }
        MailStore.Query alone =
                store.query((email, collection) -> id.equals(collection), false, false, "");
        if (kind == MailCounts.Kind.UNREAD) {
            return store.count(alone.since(store.floorOf(alone, edges)).unread());
        }
        long held = store.count(alone);
        MailStore.Coverage coverage = store.coverage(id);
        boolean whole = coverage.at != null && coverage.since == null;
        return whole ? held : Math.max(held, MailCounts.total(context, id));
    }

    private static int rank(String role) {
        int first = FIRST.indexOf(role);
        if (first >= 0) {
            return first;
        }
        int last = LAST.indexOf(role);
        return last < 0 ? FIRST.size() : FIRST.size() + 1 + last;
    }

    /**
     * Adds a row per folder of {@code email} to {@code into}, the one whose id
     * is {@code shown} on the grey of what is picked; a tap hands its id to
     * {@code open}.
     */
    static void draw(
            Host host,
            LinearLayout into,
            List<Folder> folders,
            String email,
            String shown,
            Consumer<String> open) {
        for (Folder folder : folders) {
            if (folder.email.equals(email)) {
                into.addView(row(host, folder, folder.id.equals(shown), open));
            }
        }
    }

    /** One row, on the metrics of the drawer's actions (activity_main.xml). */
    private static LinearLayout row(
            Host host, Folder folder, boolean shown, Consumer<String> open) {
        ImageView icon = new ImageView(host);
        icon.setImageResource(MailList.roleIcon(folder.role));
        icon.setImageTintList(
                ColorStateList.valueOf(
                        shown
                                ? host.getColor(R.color.accent_mark)
                                : host.resolveColor(android.R.attr.textColorPrimary)));

        TextView label = new TextView(host);
        label.setText(folder.label);
        label.setTextColor(host.resolveColor(android.R.attr.textColorPrimary));
        label.setTextSize(15);
        label.setSingleLine(true);
        label.setEllipsize(TextUtils.TruncateAt.END);
        if (shown) {
            label.setTypeface(Faces.MEDIUM);
        }

        LinearLayout row = new LinearLayout(host);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPaddingRelative(host.dp(16), 0, host.dp(14), 0);
        if (shown) {
            row.setBackgroundResource(R.drawable.nav_indicator);
            row.setForeground(host.getDrawable(R.drawable.drawer_row));
        } else {
            row.setBackgroundResource(R.drawable.drawer_row);
        }
        row.setSelected(shown);
        row.addView(icon, new LinearLayout.LayoutParams(host.dp(18), host.dp(18)));
        LinearLayout.LayoutParams labelParams =
                new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        labelParams.setMarginStart(host.dp(18));
        row.addView(label, labelParams);
        if (folder.count > 0) {
            TextView count = new TextView(host);
            count.setText(String.valueOf(folder.count));
            // NOTE: what waits to be read stands out from a mere total.
            boolean unread = folder.kind == MailCounts.Kind.UNREAD;
            count.setTextColor(
                    host.resolveColor(
                            unread
                                    ? android.R.attr.textColorPrimary
                                    : android.R.attr.textColorSecondary));
            if (unread) {
                count.setTypeface(Faces.MEDIUM);
            }
            count.setContentDescription(
                    host.getString(
                            unread ? R.string.mail_counts_unread : R.string.mail_counts_all,
                            String.valueOf(folder.count)));
            count.setTextSize(14);
            count.setPaddingRelative(host.dp(8), 0, 0, 0);
            row.addView(count);
        }
        row.setLayoutParams(
                new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, host.dp(48)));
        row.setOnClickListener(view -> open.accept(folder.id));
        return row;
    }
}
