package org.pimalaya.mail;

import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;

import java.time.LocalDate;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.BiPredicate;
import java.util.function.Consumer;
import org.pimalaya.R;
import org.pimalaya.account.AccountActivation;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SyncScope;
import org.pimalaya.client.Flags;
import org.pimalaya.ui.Avatar;
import org.pimalaya.ui.AvatarSlot;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.ui.FilterPanel;
import org.pimalaya.ui.Dates;
import org.pimalaya.ui.Faces;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.ListFilter;
import org.pimalaya.ui.ListHeader;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.SelectionBar;

/**
 * The mail screen: every mailbox of every account in one list, by day cards.
 *
 * <p>One scan of the store, IMAP selecting a mailbox at a time, down to the
 * shown frontiers' floor ({@link MailStep}), then a footer loading more. Paged
 * lazily; search, chips and badge narrow the query, never what syncs.
 */
public final class MailList implements SelectionBar.Owner {
    /** How many rows one page read brings in. */
    private static final int PAGE = 50;

    /** How many pages are kept around the scroll position. */
    private static final int CACHED_PAGES = 24;

    /** How long a burst of sync writes settles before the list redraws. */
    private static final long SETTLE_MILLIS = 400;

    /**
     * The roles the chips open, pimdir's mail roles (STORAGE section 14).
     *
     * <p>Each chip is every shown account's mailbox of that role.
     */
    private static final String[] ROLES = {"inbox", "sent", "drafts", "trash", "junk", "archive"};

    private static final int[] ROLE_LABELS = {
        R.string.mail_chip_inbox,
        R.string.mail_chip_sent,
        R.string.mail_chip_drafts,
        R.string.mail_chip_trash,
        R.string.mail_chip_junk,
        R.string.mail_chip_archive,
    };

    /** The chip label of a mail role, or 0 for a role no chip names. */
    static int roleLabel(String role) {
        for (int index = 0; index < ROLES.length; index++) {
            if (ROLES[index].equals(role)) {
                return ROLE_LABELS[index];
            }
        }
        return 0;
    }

    private static final int[] ROLE_ICONS = {
        R.drawable.ic_domain_mail,
        R.drawable.ic_send,
        R.drawable.ic_edit_note,
        R.drawable.ic_delete_bar,
        R.drawable.ic_cancel,
        R.drawable.ic_folder_open,
    };

    /** The glyph of a mail role, a folder for one no chip names. */
    static int roleIcon(String role) {
        for (int index = 0; index < ROLES.length; index++) {
            if (ROLES[index].equals(role)) {
                return ROLE_ICONS[index];
            }
        }
        return R.drawable.ic_folder_open;
    }

    /**
     * What a list shows and a pull syncs under a role chip.
     *
     * <p>Every mailbox of {@code role} of the accounts {@code filter} shows,
     * ticked or not; the filter's own scope with no chip. The outbox goes
     * with the sent chip, where its messages are headed; any other chip
     * leaves it out, neither shown nor drained.
     */
    public static SyncScope narrowed(MergedFilter filter, String role, Map<String, String> roles) {
        if (role == null) {
            return filter;
        }
        return new SyncScope() {
            @Override
            public boolean account(String email) {
                return filter.showsAccount(email);
            }

            @Override
            public boolean collection(String email, String collection) {
                if (!account(email)) {
                    return false;
                }
                if ("sent".equals(role) && Outbox.holds(collection)) {
                    return true;
                }
                return role.equals(roles.get(collection));
            }

            @Override
            public boolean trash(String email) {
                return false;
            }
        };
    }

    private final Host host;
    private final MailStore store;

    /** The foreground sync the pull and the footer's steps go through. */
    private final MailSync sync;

    /** The reader a row opens onto. */
    private final MessageView messageView;
    private final Adapter adapter = new Adapter();

    /** One reader, so pages and counts never race each other. */
    private final ExecutorService reads =
            Executors.newSingleThreadExecutor(task -> new Thread(task, "mail-list-reads"));

    /** What the list shows now; replaced whole by each reload. */
    private Layout layout = Layout.empty();

    /** The query the current layout was read under; null before the first. */
    private MailStore.Query currentQuery;

    /** Bumped by every reload, so an answer to an older one is dropped. */
    private int generation;

    /** The pages read, by index, the least recently drawn dropped first. */
    private final Map<Integer, List<Row>> pages =
            new LinkedHashMap<Integer, List<Row>>(16, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<Integer, List<Row>> eldest) {
                    return size() > CACHED_PAGES;
                }
            };

    /** The pages on their way, so a row drawn twice asks once. */
    private final Set<Integer> loading = new HashSet<>();

    private ListHeader header;

    private String query = "";

    /** The role Show picked, pimdir's mail role it narrows to, null for all. */
    private String role;

    private boolean unreadOnly;
    private boolean readOnly;
    private boolean attachmentsOnly;

    /** The panel's sections: the mailboxes shown, the role, the flags. */
    private static final String MAILBOXES = "mailboxes_on";

    private static final String SHOW = "show";

    private static final String ONLY = "only";

    /**
     * The flags offered: the ones the store's mail statements bind (seen, an
     * attachment); starred and answered wait for statements binding them.
     */
    private static final String[] ONLY_KEYS = {"unread", "read", "attachments"};

    private static final int[] ONLY_LABELS = {
        R.string.mail_chip_unread, R.string.filter_read, R.string.mail_chip_attachments,
    };

    /** What the list keeps of the mailboxes synced, drafted by the panel. */
    private ListFilter filter;

    private FilterPanel panel;

    /** The mailboxes the panel offers, by account then id, as last read. */
    private Map<String, Map<String, String>> offered = new LinkedHashMap<>();

    /** The mailboxes the drawer lists, as last read. */
    private List<MailFolders.Folder> folders = new ArrayList<>();

    /** Run once {@link #folders} changed, for the drawer to follow. */
    public Runnable onFolders = () -> {};

    /**
     * One row: the message it draws, and when the list is by thread, the
     * thread's listed messages and the subject it started under.
     */
    private record Row(
            MailStore.StoredMessage message, MailThreads.Group thread, String subject) {
        /** A message's own row. */
        static Row of(MailStore.StoredMessage message) {
            return new Row(message, null, message.subject);
        }

        /** Whether it stands for several messages. */
        boolean threaded() {
            return thread != null && thread.messages() > 1;
        }

        /** What a selection of it holds. */
        List<Picked> picked() {
            if (thread == null) {
                return List.of(Picked.of(message));
            }
            List<Picked> picked = new ArrayList<>();
            for (MailThreads.Copy copy : thread.copies) {
                picked.add(
                        new Picked(
                                copy.key(),
                                copy.seen(),
                                copy.flagged(),
                                null,
                                new String[] {copy.collection(), copy.id()}));
            }
            return picked;
        }
    }

    /**
     * One message selected: read already, or a thread's, named by {@code at},
     * its collection and link id, and read once acted on.
     */
    private record Picked(
            String key,
            boolean seen,
            boolean flagged,
            MailStore.StoredMessage message,
            String[] at) {
        static Picked of(MailStore.StoredMessage message) {
            boolean pending = message.pending();
            return new Picked(
                    keyOf(message),
                    pending || message.seen(),
                    pending || message.flagged(),
                    message,
                    null);
        }
    }

    /**
     * The messages selected one by one, keyed by their store id. A thread's
     * row selects those it held: one arriving later is not among them.
     */
    private final Map<String, Picked> selected = new LinkedHashMap<>();

    /**
     * Whether all the query lets through is selected, {@link #excluded} aside.
     */
    private boolean allSelected;

    private final Set<String> excluded = new HashSet<>();

    /** A reload asked for by a sync write, held until the burst settles. */
    private final Runnable settled = this::reload;

    /** The page a row of several messages opens onto. */
    private final ThreadPage threadPage;

    /** The list over the store, syncing through {@code sync}. */
    public MailList(Host host, MailStore store, MailSync sync, MessageView messageView) {
        this.host = host;
        this.store = store;
        this.sync = sync;
        this.messageView = messageView;
        this.threadPage = new ThreadPage(host, store, messageView, this);
        messageView.mailList = this;
        messageView.threadPage = threadPage;
    }

    /** The page showing one thread. */
    public ThreadPage threadPage() {
        return threadPage;
    }

    /**
     * The search index took in what was written: the threads may be others.
     */
    public void folded() {
        if (host.screen == Panels.MAIL && MailThreads.on(host) && query.trim().isEmpty()) {
            reload();
        } else if (host.screen == Panels.THREAD) {
            threadPage.refresh();
        } else if (host.screen == Panels.MESSAGE) {
            messageView.folded();
        }
    }

    /** Wires the list, header, chips and footer to their views. */
    public void setUp() {
        ListView list = host.findViewById(R.id.mail_list);
        header = new ListHeader(host, list, Panels.MAIL);
        header.empty(host.findViewById(R.id.mail_empty));
        header.search(
                R.string.mail_search,
                settled -> {
                    query = settled;
                    reload();
                });
        filter = new ListFilter(host, "mail", MAILBOXES, SHOW, ONLY);
        // NOTE: the store answers the filters, so a change reloads; the
        // panel's own redraw only draws it.
        panel = new FilterPanel(host, header, this::drawFilters);

        list.setAdapter(adapter);
        list.setOnItemClickListener(
                (parent, view, position, id) -> {
                    Row row = rowAt(header.rowAt(position));
                    if (row == null) {
                        return;
                    }
                    if (isSelectionMode()) {
                        toggle(row);
                        return;
                    }
                    if (row.threaded()) {
                        threadPage.open(row.message(), null);
                        return;
                    }
                    MailStore.StoredMessage draft = store.draftOf(row.message());
                    if (draft != null) {
                        messageView.compose.openDraft(draft);
                    } else {
                        messageView.open(row.message());
                    }
                });
        list.setOnItemLongClickListener(
                (parent, view, position, id) -> {
                    Row row = rowAt(header.rowAt(position));
                    if (row == null) {
                        return false;
                    }
                    toggle(row);
                    return true;
                });

        androidx.swiperefreshlayout.widget.SwipeRefreshLayout refresh =
                host.findViewById(R.id.mail_refresh);
        refresh.setColorSchemeColors(host.ui.resolveColor(android.R.attr.colorAccent));
        refresh.setOnRefreshListener(
                () -> {
                    refresh.setRefreshing(false);
                    sync.syncMail(role);
                });

        // NOTE: a first pass lands its pages one write at a time, and the
        // top of the list is what has to show while the rest fills in.
        MailState.of(host).onWrite =
                () ->
                        host.postAlive(
                                () -> {
                                    host.main.removeCallbacks(settled);
                                    host.main.postDelayed(settled, SETTLE_MILLIS);
                                });
    }

    /** Whether the list shows one row per thread; on until turned off. */
    public static boolean byThread(android.content.Context context) {
        return MailThreads.on(context);
    }

    /** Groups the list by thread, or shows each message alone. */
    public static void setByThread(android.content.Context context, boolean on) {
        MailThreads.setOn(context, on);
    }

    /** The list's one reader, for reads kept off the sync's thread. */
    public java.util.concurrent.Executor reads() {
        return reads;
    }

    /** The list's header: title, search and chips. */
    public ListHeader header() {
        return header;
    }

    /**
     * Reads the list's shape from the store again and swaps it in whole.
     *
     * <p>Counts, per-day counts, the badge and the pages around the scroll, so
     * the screen never flashes through placeholders. A mailbox ticked but no
     * longer synced narrows nothing, having no pill to take it off by.
     */
    public void reload() {
        int asked = ++generation;
        ListView list = host.findViewById(R.id.mail_list);
        int around = Math.max(0, header.rowAt(list.getFirstVisiblePosition()));
        ListFilter.State kept = this.filter.applied();
        Set<String> roleOn = kept.set(SHOW);
        role = roleOn.isEmpty() ? null : roleOn.iterator().next();
        unreadOnly = kept.set(ONLY).contains("unread");
        readOnly = kept.set(ONLY).contains("read");
        attachmentsOnly = kept.set(ONLY).contains("attachments");
        Set<String> ticked = new HashSet<>(kept.set(MAILBOXES));
        drawFilters();
        MergedFilter filter = MergedFilter.of(host, PimDomain.MAIL);
        String narrowing = role;
        String words = query;
        Integer seen = unreadOnly == readOnly ? null : Integer.valueOf(unreadOnly ? 0 : 1);
        boolean attachments = attachmentsOnly;
        boolean threading = MailThreads.on(host) && query.trim().isEmpty();
        String outboxLabel = store.outbox().outboxName();
        String undated = host.getString(R.string.date_unknown);

        reads.execute(
                () -> {
                    Map<String, String> roles = store.roles();
                    BiPredicate<String, String> synced =
                            narrowed(filter, narrowing, roles)::collection;
                    List<MailStore.Edge> edges = store.edges();
                    Map<String, Map<String, String>> found = offeredOf(filter, edges);
                    Set<String> offers = new HashSet<>();
                    for (Map<String, String> mailboxes : found.values()) {
                        offers.addAll(mailboxes.keySet());
                    }
                    ticked.retainAll(offers);
                    List<MailFolders.Folder> listing = MailFolders.of(host, store, filter, edges);
                    // NOTE: the mailboxes ticked, any when none is; one left out
                    // of this list alone still syncs.
                    BiPredicate<String, String> shown =
                            (email, collection) ->
                                    (ticked.isEmpty() || ticked.contains(collection))
                                            && synced.test(email, collection);
                    MailStore.Query wanted = store.query(shown, seen, attachments, words);

                    Map<String, String> windows = new HashMap<>();
                    Map<String, String> mailboxWindows = new HashMap<>();
                    for (MailStore.Edge edge : edges) {
                        if (!windows.containsKey(edge.accountEmail)) {
                            windows.put(edge.accountEmail, store.windowOf(edge.accountEmail));
                        }
                        mailboxWindows.put(edge.collection, store.mailboxWindow(edge.collection));
                    }
                    long badge = badge(filter, windows);

                    // NOTE: a search covers every stored message; the list
                    // reaches down to its floor otherwise, ending on the
                    // footer that loads more.
                    String floor = null;
                    Footer footer = null;
                    if (words.trim().isEmpty()) {
                        floor = store.floorOf(wanted, edges);
                        footer = footerOf(wanted, edges, roles);
                    }
                    MailStore.Query listed = wanted.since(floor);

                    List<MailStore.StoredMessage> outbox = new ArrayList<>();
                    for (MailStore.StoredMessage message : store.outbox().outgoing()) {
                        if (shown.test(message.accountEmail, message.collection)
                                && seen == null
                                && !attachments
                                && matches(message, words)) {
                            outbox.add(message);
                        }
                    }

                    int minutes = offsetMinutes();
                    List<MailThreads.Group> threads =
                            threading ? store.threads(listed, minutes) : null;
                    List<MailStore.Day> days =
                            threads == null
                                    ? store.countByDay(listed, minutes)
                                    : MailThreads.days(threads);
                    long shownUnread = store.count(listed.unread());
                    Layout next = Layout.of(host, outbox, outboxLabel, undated, days, shownUnread);
                    if (threads != null) {
                        next.threads = threads;
                        next.messages = outbox.size();
                        for (MailThreads.Group thread : threads) {
                            next.messages += thread.copies.size();
                        }
                    }
                    next.days = days;
                    next.minutes = minutes;
                    next.footer = footer;
                    next.windows = mailboxWindows;
                    next.roles = roles;

                    // NOTE: the pages around where the list stands, read
                    // before the swap, so the rows on screen stay drawn.
                    Map<Integer, List<Row>> read = new HashMap<>();
                    int first = Math.max(0, around - outbox.size()) / PAGE;
                    MailStore.StoredMessage after = null;
                    for (int page = Math.max(0, first - 1); page <= first + 1; page++) {
                        if ((long) page * PAGE >= next.synced) {
                            break;
                        }
                        List<Row> rows = read(listed, next, after, page);
                        read.put(page, rows);
                        after = lastOf(rows);
                    }

                    host.postAlive(
                            () -> {
                                if (asked != generation) {
                                    return;
                                }
                                currentQuery = listed;
                                header.searchError(listed.refusal);
                                layout = next;
                                offered = found;
                                drawFilters();
                                if (!listing.equals(folders)) {
                                    folders = listing;
                                    onFolders.run();
                                }
                                pages.clear();
                                loading.clear();
                                pages.putAll(read);
                                host.showMailBadge((int) Math.min(Integer.MAX_VALUE, badge));
                                render();
                            });
                });
    }

    /**
     * Adds the rows of {@code email}'s synced mailboxes to {@code into}, the
     * drawer's, a tap handing a mailbox's id to {@code open}.
     */
    public void drawFolders(
            LinearLayout into, String email, java.util.function.Consumer<String> open) {
        ListFilter.State on = filter.applied();
        Set<String> mailboxes = on.set(MAILBOXES);
        boolean alone = mailboxes.size() == 1 && on.set(SHOW).isEmpty();
        String shown = alone ? mailboxes.iterator().next() : null;
        MailFolders.draw(host, into, folders, email, shown, open);
    }

    /**
     * Shows one mailbox alone, whole: any other filter and the search go.
     *
     * <p>The filter the panel edits, so its pill takes the mailbox off again.
     */
    public void openFolder(String collection) {
        ListFilter.State on = filter.applied();
        on.set(SHOW).clear();
        on.set(ONLY).clear();
        on.set(MAILBOXES).clear();
        on.set(MAILBOXES).add(collection);
        filter.save();
        query = "";
        header.clearSearch();
        if (isSelectionMode()) {
            exitSelection();
        }
        ((ListView) host.findViewById(R.id.mail_list)).setSelection(0);
        reload();
    }

    /**
     * The mailboxes the panel offers: those of the accounts listed that the
     * account's settings sync, by account then id, each under its name.
     *
     * <p>On {@link #reads}.
     */
    private Map<String, Map<String, String>> offeredOf(
            MergedFilter synced, List<MailStore.Edge> edges) {
        List<String> emails = new ArrayList<>();
        for (MailStore.Edge edge : edges) {
            if (!emails.contains(edge.accountEmail)) {
                emails.add(edge.accountEmail);
            }
        }
        Map<String, Map<String, String>> found = new LinkedHashMap<>();
        for (PimdirCollections.Stored mailbox : store.loadMailboxes(emails)) {
            if (synced.accepts(mailbox.accountEmail, mailbox.id)) {
                found.computeIfAbsent(mailbox.accountEmail, key -> new LinkedHashMap<>())
                        .put(mailbox.id, store.mailboxLabel(mailbox));
            }
        }
        return found;
    }

    /**
     * The filter panel: the mailboxes synced, then the role, then the flags,
     * each change reloading the list.
     */
    private void drawFilters() {
        ListFilter.State edited = filter.applied();
        Runnable changed =
                () -> {
                    filter.save();
                    reload();
                };
        String[] shows = new String[ROLES.length + 1];
        int[] showLabels = new int[ROLES.length + 1];
        shows[0] = "all";
        showLabels[0] = R.string.filter_any;
        for (int index = 0; index < ROLES.length; index++) {
            shows[index + 1] = ROLES[index];
            showLabels[index + 1] = ROLE_LABELS[index];
        }
        panel.begin();
        panel.collections(
                "mailboxes", R.string.filter_mailboxes, offered, edited.set(MAILBOXES), changed);
        panel.choice("show", R.string.filter_role, shows, showLabels, edited.set(SHOW), changed);
        panel.checks(
                "only", R.string.filter_flags, ONLY_KEYS, ONLY_LABELS, edited.set(ONLY), changed);
        panel.end(filter.applied().active());
    }

    /**
     * Draws the layout: the rows, the line under the title, the empty state.
     */
    private void render() {
        adapter.notifyDataSetChanged();
        updateSelectionUi();

        android.content.res.Resources resources = host.getResources();
        int rows = (int) Math.min(Integer.MAX_VALUE, layout.messages);
        int unread = (int) Math.min(Integer.MAX_VALUE, layout.unread);
        header.meta(
                unread > 0
                        ? resources.getQuantityString(
                                R.plurals.mail_meta_unread, unread, unread, rows)
                        : resources.getQuantityString(R.plurals.mail_meta, rows, rows));
        // NOTE: an empty list with more to load shows its footer instead.
        host.findViewById(R.id.mail_empty)
                .setVisibility(rows == 0 && layout.footer == null ? View.VISIBLE : View.GONE);
    }

    /** One step the footer takes: an account's, or one mailbox's alone. */
    public static final class Step {
        /** The account stepped. */
        public final String email;

        /** The mailbox stepped alone, null for the account's step. */
        public final String only;

        /** A step of {@code email}, of its mailbox {@code only} if not null. */
        public Step(String email, String only) {
            this.email = email;
            this.only = only;
        }
    }

    /**
     * What the footer offers: the steps a tap takes ({@link MailStep}).
     *
     * <p>Also whether any steps one mailbox alone, which its line says.
     */
    private static final class Footer {
        final List<Step> steps;
        final boolean perMailbox;

        Footer(List<Step> steps, boolean perMailbox) {
            this.steps = steps;
            this.perMailbox = perMailbox;
        }
    }

    /**
     * The footer under {@code wanted}, null for none, over shown accounts on.
     *
     * <p>Each account takes one step while it has more ({@link MailWindow#more}),
     * over the one mailbox the view shows when it shows one of several; junk
     * or trash only when shown alone ({@link MailStore#moreAlone}). Whole mailboxes
     * take no part.
     */
    private Footer footerOf(
            MailStore.Query wanted, List<MailStore.Edge> edges, Map<String, String> roles) {
        Map<String, List<String>> more = new LinkedHashMap<>();
        Map<String, Integer> stepped = new HashMap<>();
        Map<String, List<MailStore.Edge>> quiet = new LinkedHashMap<>();
        Set<String> showing = new HashSet<>();
        List<Step> steps = new ArrayList<>();
        for (MailStore.Edge edge : edges) {
            // NOTE: an account that is off loads nothing.
            boolean held =
                    wanted.holds(edge.collection)
                            && AccountActivation.enabled(host, edge.accountEmail);
            if (MailOffline.whole(host, edge.collection)) {
                continue;
            }
            if (!MailBodies.downloads(roles.get(edge.collection), false)) {
                if (held) {
                    quiet.computeIfAbsent(edge.accountEmail, email -> new ArrayList<>())
                            .add(edge);
                }
                continue;
            }
            String accountId = store.accountIdOf(edge.accountEmail);
            boolean whole = MailPolicy.keepsAllMail(host, accountId);
            stepped.merge(edge.accountEmail, 1, Integer::sum);
            if (held) {
                showing.add(edge.accountEmail);
            }
            // NOTE: one step per account, every account stepping from its
            // frontier (WidenStep, GmailStep), so Load more brings each a
            // step of the merged list rather than a step of each mailbox.
            boolean left =
                    whole
                            ? MailWindow.more(host, accountId)
                            : MailWindow.more(host, accountId, edge.collection);
            if (held && left) {
                more.computeIfAbsent(edge.accountEmail, email -> new ArrayList<>())
                        .add(edge.collection);
            }
        }
        for (Map.Entry<String, List<MailStore.Edge>> account : quiet.entrySet()) {
            String email = account.getKey();
            MailStore.Edge alone = account.getValue().get(0);
            if (!showing.contains(email)
                    && account.getValue().size() == 1
                    && store.moreAlone(alone)) {
                steps.add(new Step(email, alone.collection));
            }
        }
        for (Map.Entry<String, List<String>> account : more.entrySet()) {
            String email = account.getKey();
            String only = null;
            if (account.getValue().size() == 1 && stepped.get(email) > 1) {
                only = account.getValue().get(0);
                // NOTE: a mailbox stepped alone down to all of its mail has
                // nothing more to load, whatever its account's others hold.
                if (!MailWindow.more(host, store.accountIdOf(email), only)) {
                    continue;
                }
            }
            steps.add(new Step(email, only));
        }
        if (steps.isEmpty()) {
            return null;
        }
        return new Footer(steps, false);
    }

    /**
     * The badge: unread mail within each account's window.
     *
     * <p>Every mailbox the filter shows, chips and search aside.
     */
    private long badge(MergedFilter filter, Map<String, String> windows) {
        long badge = 0;
        for (Map.Entry<String, String> window : windows.entrySet()) {
            String email = window.getKey();
            MailStore.Query mail =
                    store.query(
                            (account, collection) ->
                                    account.equals(email) && filter.accepts(account, collection),
                            false,
                            false,
                            "");
            badge += store.unread(mail.since(window.getValue()));
        }
        return badge;
    }

    /**
     * The line under the footer's button: about how many a step brings.
     *
     * <p>Per account, or per mailbox ({@code perMailbox}), and what network it
     * waits for unless {@code allowed} on this one.
     */
    static String info(android.content.Context context, boolean allowed, boolean perMailbox) {
        String line =
                context.getResources()
                        .getQuantityString(
                                perMailbox
                                        ? R.plurals.mail_more_info_mailbox
                                        : R.plurals.mail_more_info,
                                MailStep.COUNT,
                                MailStep.COUNT);
        if (allowed) {
            return line;
        }
        int waits =
                MailNetwork.onMobileData(context)
                        ? R.string.mail_more_network
                        : R.string.mail_more_wifi;
        return line + " · " + context.getString(waits);
    }

    /** What the footer's button offers. */
    enum FooterState {
        /** Load more: a tap takes the next step. */
        LOAD,
        /** A step or another pass holds the sync: disabled, loading. */
        LOADING,
        /** No network mail may sync on: disabled, its line saying so. */
        WAITING
    }

    /**
     * The footer's state: waiting for a network, loading while busy, else ready.
     *
     * <p>Loading while the sync is held, so a second tap queues nothing.
     */
    static FooterState footerState(boolean allowed, boolean busy) {
        if (!allowed) {
            return FooterState.WAITING;
        }
        return busy ? FooterState.LOADING : FooterState.LOAD;
    }

    /** Redraws the footer, a sync having started or ended. */
    public void redrawFooter() {
        if (layout.footer != null) {
            adapter.notifyDataSetChanged();
        }
    }

    /** The list's footer: "Load more" and the line under it. */
    private View footer(View recycled, ViewGroup parent) {
        View view = recycled;
        if (view == null) {
            view = LayoutInflater.from(host).inflate(R.layout.item_mail_window, parent, false);
        }
        Footer footer = layout.footer;
        boolean allowed = sync.mailAllowed();
        FooterState state = footerState(allowed, sync.syncHeld());
        android.widget.Button load = view.findViewById(R.id.mail_window_load);
        load.setEnabled(state == FooterState.LOAD);
        load.setAlpha(state == FooterState.LOAD ? 1f : 0.6f);
        load.setText(
                state == FooterState.LOADING ? R.string.mail_more_loading : R.string.mail_more_load);
        load.setOnClickListener(tapped -> sync.loadMore(footer.steps));
        ((TextView) view.findViewById(R.id.mail_window_info))
                .setText(info(host, allowed, footer.perMailbox));
        return view;
    }

    /** The device's offset from UTC today, in minutes. */
    private static int offsetMinutes() {
        return TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 60_000;
    }

    /** Where a page's read starts: below a sort key, past some of its rows. */
    static final class Seek {
        final String key;
        final long skip;

        Seek(String key, long skip) {
            this.key = key;
            this.skip = skip;
        }
    }

    /**
     * Where synced row {@code row} is read from, by the per-day counts.
     *
     * <p>{@code days} newest first, undated last, {@code minutes} off UTC:
     * below the next day's first instant, past its day's earlier rows; undated
     * below {@link #UNDATED}. Null past the counted rows.
     */
    static Seek seek(List<MailStore.Day> days, int minutes, long row) {
        long before = 0;
        for (MailStore.Day day : days) {
            if (row < before + day.count) {
                String key = day.day == null ? UNDATED : keyAfter(day.day, minutes);
                return new Seek(key, row - before);
            }
            before += day.count;
        }
        return null;
    }

    /**
     * The sort key of the first instant of the day after {@code day}.
     *
     * <p>On a wall clock {@code minutes} off UTC, shaped as the store writes.
     */
    private static String keyAfter(String day, int minutes) {
        return LocalDate.parse(day)
                .plusDays(1)
                .atStartOfDay(ZoneOffset.UTC)
                .minusMinutes(minutes)
                .format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.ROOT));
    }

    /** A sort key above the undated one ('') and below every date. */
    static final String UNDATED = "0";

    /** Whether the search finds a waiting message in its sender or subject. */
    private static boolean matches(MailStore.StoredMessage message, String words) {
        return words.isEmpty()
                || (message.subject + " " + message.fromName + " " + message.fromAddress)
                        .toLowerCase(java.util.Locale.ROOT)
                        .contains(words);
    }

    /**
     * The list's shape: waiting messages on top, then one section per day.
     *
     * <p>Each sized by its count, with where each header falls.
     */
    private static final class Layout {
        final List<MailStore.StoredMessage> outbox;

        /** How many synced rows follow the waiting ones. */
        final long synced;

        /** How many shown rows are unread. */
        final long unread;

        final List<String> labels = new ArrayList<>();

        /** Each section's first row, counted from the first waiting one. */
        final List<Long> firstRow = new ArrayList<>();

        final List<Long> rowCount = new ArrayList<>();

        /** Each section's header position. */
        int[] headerAt = new int[0];

        /** The footer the list ends on, null for none. */
        Footer footer;

        /** Each mailbox's frontier, null for all mail, for rows not held. */
        Map<String, String> windows = Map.of();

        /** Each mailbox's role, by collection id. */
        Map<String, String> roles = Map.of();

        /** The rows by thread, newest first; null for one row per message. */
        List<MailThreads.Group> threads;

        /** How many messages the rows stand for, the waiting ones included. */
        long messages;

        int size;

        /** The per-day counts laid out, newest first, undated last. */
        List<MailStore.Day> days = List.of();

        /** The wall clock's offset from UTC the days were counted on. */
        int minutes;

        /** Where synced row {@code row} is read from. */
        Seek seek(long row) {
            return MailList.seek(days, minutes, row);
        }

        private Layout(List<MailStore.StoredMessage> outbox, long synced, long unread) {
            this.outbox = outbox;
            this.synced = synced;
            this.unread = unread;
            this.messages = outbox.size() + synced;
        }

        static Layout empty() {
            return new Layout(List.of(), 0, 0);
        }

        /**
         * Lays the counts out: the outbox, then days by label.
         *
         * <p>Consecutive days sharing a label (two weeks ago) share a card.
         */
        static Layout of(
                Host host,
                List<MailStore.StoredMessage> outbox,
                String outboxLabel,
                String undated,
                List<MailStore.Day> days,
                long unread) {
            long synced = 0;
            for (MailStore.Day day : days) {
                synced += day.count;
            }
            Layout layout = new Layout(outbox, synced, unread);

            long row = 0;
            if (!outbox.isEmpty()) {
                layout.add(outboxLabel, row, outbox.size(), false);
                row += outbox.size();
            }
            boolean daysStarted = false;
            for (MailStore.Day day : days) {
                if (day.count <= 0) {
                    continue;
                }
                String label = day.day == null ? undated : labelOf(host, day.day, undated);
                layout.add(label, row, day.count, daysStarted);
                daysStarted = true;
                row += day.count;
            }
            layout.place();
            return layout;
        }

        private void add(String label, long first, long count, boolean merge) {
            int last = labels.size() - 1;
            if (merge && last >= 0 && labels.get(last).equals(label)) {
                rowCount.set(last, rowCount.get(last) + count);
                return;
            }
            labels.add(label);
            firstRow.add(first);
            rowCount.add(count);
        }

        private void place() {
            headerAt = new int[labels.size()];
            long position = 0;
            for (int section = 0; section < labels.size(); section++) {
                headerAt[section] = (int) Math.min(Integer.MAX_VALUE, position);
                position += 1 + rowCount.get(section);
            }
            size = (int) Math.min(Integer.MAX_VALUE, position);
        }

        long rows() {
            return outbox.size() + synced;
        }

        /** The section a position falls in. */
        int sectionAt(int position) {
            int low = 0;
            int high = headerAt.length - 1;
            while (low < high) {
                int middle = (low + high + 1) >>> 1;
                if (headerAt[middle] <= position) {
                    low = middle;
                } else {
                    high = middle - 1;
                }
            }
            return low;
        }

        boolean isHeader(int position) {
            return headerAt.length > 0 && headerAt[sectionAt(position)] == position;
        }

        /** A position's row, from the first waiting one; -1 at a header. */
        long rowAt(int position) {
            if (position < 0 || position >= size || headerAt.length == 0) {
                return -1;
            }
            int section = sectionAt(position);
            if (headerAt[section] == position) {
                return -1;
            }
            return firstRow.get(section) + (position - headerAt[section] - 1);
        }

        /** The background a row draws with, by its place in its card. */
        int shapeAt(int position) {
            int section = sectionAt(position);
            long offset = position - headerAt[section] - 1;
            boolean first = offset == 0;
            boolean last = offset == rowCount.get(section) - 1;
            if (first && last) {
                return R.drawable.row_card_single;
            }
            if (first) {
                return R.drawable.row_card_top;
            }
            return last ? R.drawable.row_card_bottom : R.drawable.row_card_middle;
        }

        /** A day of the store's count, labelled the way a row's day is. */
        private static String labelOf(Host host, String day, String undated) {
            try {
                long noon =
                        LocalDate.parse(day)
                                .atTime(12, 0)
                                .atZone(ZoneId.systemDefault())
                                .toInstant()
                                .toEpochMilli();
                String label = Dates.day(host, noon);
                return label.isEmpty() ? undated : label;
            } catch (RuntimeException error) {
                return undated;
            }
        }
    }

    /**
     * The row a position draws, null at a header or while paging.
     *
     * <p>A missing page is asked for.
     */
    private Row rowAt(int position) {
        long row = layout.rowAt(position);
        if (row < 0) {
            return null;
        }
        if (row < layout.outbox.size()) {
            return Row.of(layout.outbox.get((int) row));
        }
        long synced = row - layout.outbox.size();
        int page = (int) (synced / PAGE);
        int offset = (int) (synced % PAGE);

        List<Row> rows = pages.get(page);
        if (rows == null) {
            load(page);
            return null;
        }
        // NOTE: the next page too, so a steady scroll finds it read.
        if (offset > PAGE / 2 && (long) (page + 1) * PAGE < layout.synced) {
            load(page + 1);
        }
        return offset < rows.size() ? rows.get(offset) : null;
    }

    /** The last message of a whole page, which the next follows; else null. */
    private static MailStore.StoredMessage lastOf(List<Row> rows) {
        Row last = rows == null || rows.size() < PAGE ? null : rows.get(PAGE - 1);
        return last == null ? null : last.message();
    }

    /**
     * Reads one page: by keyset after the page before when read.
     *
     * <p>Else from the start of its day: what a fling costs.
     */
    private void load(int page) {
        if (pages.containsKey(page) || currentQuery == null || !loading.add(page)) {
            return;
        }
        int asked = generation;
        MailStore.Query listed = currentQuery;
        Layout shown = layout;
        MailStore.StoredMessage after = lastOf(pages.get(page - 1));

        reads.execute(
                () -> {
                    List<Row> rows = read(listed, shown, after, page);
                    host.postAlive(
                            () -> {
                                if (asked != generation) {
                                    return;
                                }
                                loading.remove(page);
                                pages.put(page, rows);
                                adapter.notifyDataSetChanged();
                            });
                });
    }

    /**
     * One page: after {@code after}, else from its first row's day start.
     *
     * <p>The day start comes from the layout's day counts
     * ({@link Layout#seek}). By thread, the messages the page's rows draw,
     * a row whose message is gone staying empty until the next reload.
     */
    private List<Row> read(
            MailStore.Query listed, Layout shown, MailStore.StoredMessage after, int page) {
        long first = (long) page * PAGE;
        if (shown.threads != null) {
            return threads(shown.threads, (int) first);
        }
        List<MailStore.StoredMessage> messages;
        Seek seek = after != null || first == 0 ? null : shown.seek(first);
        if (seek == null) {
            messages = store.page(listed, after, first, PAGE);
        } else {
            messages = store.pageBelow(listed, seek.key, seek.skip, PAGE);
        }
        List<Row> rows = new ArrayList<>(messages.size());
        for (MailStore.StoredMessage message : messages) {
            rows.add(Row.of(message));
        }
        return rows;
    }

    /** One page of the rows by thread, from row {@code first}. */
    private List<Row> threads(List<MailThreads.Group> threads, int first) {
        List<MailThreads.Group> page =
                threads.subList(
                        Math.min(first, threads.size()), Math.min(first + PAGE, threads.size()));
        List<String[]> keys = new ArrayList<>();
        for (MailThreads.Group thread : page) {
            keys.add(new String[] {thread.newest().collection(), thread.newest().id()});
        }
        for (MailThreads.Group thread : page) {
            if (thread.messages() > 1) {
                keys.add(new String[] {thread.oldest().collection(), thread.oldest().id()});
            }
        }
        List<MailStore.StoredMessage> messages = store.messages(keys);
        List<Row> rows = new ArrayList<>(page.size());
        int next = page.size();
        for (int at = 0; at < page.size(); at++) {
            MailStore.StoredMessage newest = messages.get(at);
            MailStore.StoredMessage oldest =
                    page.get(at).messages() > 1 ? messages.get(next++) : newest;
            rows.add(
                    newest == null
                            ? null
                            : new Row(
                                    newest,
                                    page.get(at),
                                    oldest == null ? newest.subject : oldest.subject));
        }
        return rows;
    }

    /**
     * When a row says it arrived: a time today or yesterday, else a date.
     *
     * <p>Older headers only say how long ago, so the row names the date.
     */
    private String timeOf(MailStore.StoredMessage message) {
        if (message.stamp <= 0) {
            return "";
        }
        String day = Dates.day(host, message.stamp);
        if (day.equals(host.getString(R.string.date_today))
                || day.equals(host.getString(R.string.date_yesterday))) {
            return Dates.time(host, message.stamp);
        }
        return Dates.date(host, message.stamp);
    }

    private final class Adapter extends BaseAdapter {
        @Override
        public int getCount() {
            return layout.size + (layout.footer != null ? 1 : 0);
        }

        /** Whether a position is the footer past the last message. */
        private boolean isFooter(int position) {
            return layout.footer != null && position == layout.size;
        }

        @Override
        public Object getItem(int position) {
            return rowAt(position);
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
            if (isFooter(position)) {
                return 2;
            }
            return layout.isHeader(position) ? 1 : 0;
        }

        @Override
        public boolean isEnabled(int position) {
            return !isFooter(position) && !layout.isHeader(position);
        }

        @Override
        public View getView(int position, View recycled, ViewGroup parent) {
            if (isFooter(position)) {
                return footer(recycled, parent);
            }
            if (layout.isHeader(position)) {
                View view = recycled;
                if (view == null) {
                    view =
                            LayoutInflater.from(parent.getContext())
                                    .inflate(R.layout.item_section, parent, false);
                }
                ((TextView) view).setText(layout.labels.get(layout.sectionAt(position)));
                return view;
            }

            View view = recycled;
            if (view == null) {
                view = LayoutInflater.from(host).inflate(R.layout.item_message, parent, false);
            }
            int shape = layout.shapeAt(position);
            view.findViewById(R.id.row_card).setBackgroundResource(shape);
            view.findViewById(R.id.message_divider)
                    .setVisibility(
                            shape == R.drawable.row_card_top || shape == R.drawable.row_card_single
                                    ? View.GONE
                                    : View.VISIBLE);

            Row row = rowAt(position);
            if (row == null) {
                placeholder(view);
            } else {
                bind(view, row.message(), isSelected(row));
                bindThread(view, row);
            }
            return view;
        }
    }

    /** A row whose page is on its way: its card, empty. */
    private void placeholder(View view) {
        ((TextView) view.findViewById(R.id.message_subject)).setText("");
        ((TextView) view.findViewById(R.id.message_from)).setText("");
        ((TextView) view.findViewById(R.id.message_date)).setText("");
        ((TextView) view.findViewById(R.id.message_origin)).setText("");
        AvatarSlot.bind(host, view, "", "", null, false);
        view.findViewById(R.id.message_unread).setVisibility(View.GONE);
        view.findViewById(R.id.message_star).setVisibility(View.GONE);
        view.findViewById(R.id.message_attachment).setVisibility(View.GONE);
        view.findViewById(R.id.message_answered).setVisibility(View.GONE);
        view.findViewById(R.id.message_count).setVisibility(View.GONE);
        back(view, false, false);
    }

    /** Steps a row back, its body not on the phone, or brings it forward. */
    private void back(View view, boolean back, boolean picked) {
        int ink = Faces.ink(host, back);
        ((TextView) view.findViewById(R.id.message_from)).setTextColor(ink);
        ((TextView) view.findViewById(R.id.message_subject)).setTextColor(ink);
        AvatarSlot.back(view, back, picked);
    }

    /**
     * What a row whose body is not held says, 0 for nothing.
     *
     * <p>Failed every attempt; on its way from the frontier (not junk or trash)
     * or owed ({@link MailOwed}); else not downloaded, gone included.
     */
    private int notOnPhone(MailStore.StoredMessage message) {
        if (message.bodied) {
            return 0;
        }
        boolean taken =
                MailBodies.takes(
                        message.sortKey,
                        layout.windows.get(message.collection),
                        layout.roles.get(message.collection),
                        MailOffline.whole(host, message.collection));
        String key = MailOwed.key(message.collection, message.id);
        if (MailState.of(host).failed.contains(key) || MailPoison.poisoned(host, key)) {
            return R.string.mail_row_failed;
        }
        if (MailState.of(host).gone.contains(key)) {
            return R.string.mail_row_not_downloaded;
        }
        boolean owed = MailOwed.owed(host, message.collection, message.id);
        return taken || owed ? 0 : R.string.mail_row_not_downloaded;
    }

    /**
     * What a thread's row says beside its newest message: how many there are,
     * the subject they started under, and whether any is unread or marked.
     */
    private void bindThread(View view, Row row) {
        TextView count = view.findViewById(R.id.message_count);
        count.setVisibility(row.threaded() ? View.VISIBLE : View.GONE);
        if (row.thread() == null || row.thread().copies.size() == 1) {
            return;
        }
        unread(view, row.thread().unread());
        view.findViewById(R.id.message_star)
                .setVisibility(row.thread().flagged() ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.message_attachment)
                .setVisibility(row.thread().attachment() ? View.VISIBLE : View.GONE);
        if (!row.threaded()) {
            return;
        }
        int messages = row.thread().messages();
        count.setText(String.valueOf(messages));
        count.setContentDescription(
                host.getResources().getQuantityString(R.plurals.mail_meta, messages, messages));
        TextView subject = view.findViewById(R.id.message_subject);
        subject.setText(
                row.subject().isEmpty()
                        ? host.getString(R.string.message_no_subject)
                        : row.subject());
    }

    /** Marks a row unread, by its dot and its bold lines, or not. */
    private static void unread(View view, boolean unread) {
        int face = unread ? Typeface.BOLD : Typeface.NORMAL;
        view.findViewById(R.id.message_unread).setVisibility(unread ? View.VISIBLE : View.GONE);
        ((TextView) view.findViewById(R.id.message_from)).setTypeface(null, face);
        ((TextView) view.findViewById(R.id.message_subject)).setTypeface(null, face);
    }

    /** One message's row, as the list and a thread's page draw it. */
    void bind(View view, MailStore.StoredMessage message, boolean picked) {
        TextView subject = view.findViewById(R.id.message_subject);
        TextView from = view.findViewById(R.id.message_from);
        TextView date = view.findViewById(R.id.message_date);

        subject.setText(
                message.subject.isEmpty()
                        ? host.getString(R.string.message_no_subject)
                        : message.subject);
        from.setText(who(message));
        date.setText(timeOf(message));
        // NOTE: a waiting message says it is waiting, not that it is in the
        // outbox: the reader asks whether it went. A refused one says so.
        int missing = notOnPhone(message);
        ((TextView) view.findViewById(R.id.message_origin))
                .setText(
                        state(message)
                                + " · "
                                + message.accountEmail
                                + (missing == 0 ? "" : " · " + host.getString(missing)));
        back(view, !message.bodied, picked);

        // NOTE: keyed by address alone, so a sender respelling their name
        // keeps the colour the eye learned.
        boolean addressed = message.recipients != null && !message.recipients.isEmpty();
        String face = addressed ? message.recipients.get(0).address() : message.fromAddress;
        AvatarSlot.bind(
                host,
                view,
                Avatar.letter(face),
                message.recipients == null || addressed ? 0 : roleIcon("drafts"),
                face,
                null,
                picked);
        unread(view, !message.seen() && !message.pending());
        view.findViewById(R.id.message_count).setVisibility(View.GONE);

        bindMarks(view, message);
    }

    /**
     * Whom a row names: the sender, or for a draft, whose sender is the reader,
     * the word that it is one and whom it is written to.
     */
    private CharSequence who(MailStore.StoredMessage message) {
        if (message.recipients == null) {
            return message.sender().isEmpty()
                    ? host.getString(R.string.message_no_sender)
                    : message.sender();
        }
        List<String> names = new ArrayList<>();
        for (MailStore.StoredMessage.Recipient recipient : message.recipients) {
            names.add(recipient.shown());
        }
        String draft = host.getString(R.string.message_draft);
        SpannableString line =
                new SpannableString(
                        draft
                                + " · "
                                + (names.isEmpty()
                                        ? host.getString(R.string.message_draft_no_recipient)
                                        : host.getString(
                                                R.string.message_to, String.join(", ", names))));
        line.setSpan(
                new ForegroundColorSpan(host.getColor(R.color.accent_ink)),
                0,
                draft.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        return line;
    }

    /** What a row says of where its message stands. */
    private String state(MailStore.StoredMessage message) {
        if (message.uncertain) {
            return host.getString(R.string.message_send_uncertain);
        }
        if (message.failed) {
            return host.getString(R.string.message_send_failed);
        }
        if (message.pending()) {
            return host.getString(R.string.message_pending);
        }
        // NOTE: deleted on a server expunging no single message, so still
        // listed until something expunges the mailbox.
        return message.deleted()
                ? message.mailboxLabel + " · " + host.getString(R.string.message_marked_deleted)
                : message.mailboxLabel;
    }

    /**
     * The marks: star, paperclip and replied, each only when it holds.
     */
    private void bindMarks(View view, MailStore.StoredMessage message) {
        view.findViewById(R.id.message_star)
                .setVisibility(message.flagged() ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.message_attachment)
                .setVisibility(message.hasAttachment ? View.VISIBLE : View.GONE);
        view.findViewById(R.id.message_answered)
                .setVisibility(message.answered() ? View.VISIBLE : View.GONE);
    }

    /** Whether a selection is under way. */
    public boolean isSelectionMode() {
        return allSelected || !selected.isEmpty();
    }

    /** What a message is known by in the selection, across accounts. */
    private static String keyOf(MailStore.StoredMessage message) {
        return message.pending()
                ? "\u0001queued/" + message.queued.id()
                : MailThreads.keyOf(message.collection, message.id);
    }

    private boolean isSelected(Row row) {
        for (Picked picked : row.picked()) {
            if (allSelected ? excluded.contains(picked.key()) : selected.containsKey(picked.key())) {
                return !allSelected;
            }
        }
        return allSelected;
    }

    /**
     * How many messages the selection holds, one a thread's row holds in two
     * mailboxes counted once.
     */
    private long selectedCount() {
        if (allSelected && layout.threads != null) {
            long count = 0;
            for (MailStore.StoredMessage message : layout.outbox) {
                count += excluded.contains(keyOf(message)) ? 0 : 1;
            }
            for (MailThreads.Group thread : layout.threads) {
                count += leftOut(thread, excluded) ? 0 : thread.messages();
            }
            return count;
        }
        if (allSelected) {
            return Math.max(0, layout.messages - excluded.size());
        }
        Set<String> messages = new HashSet<>();
        for (Picked picked : selected.values()) {
            messages.add(
                    picked.at() == null
                            ? picked.key()
                            : PimdirAccount.accountIdOf(picked.at()[0]) + "/" + picked.at()[1]);
        }
        return messages.size();
    }

    /**
     * Whether a thread's row was taken out of all selected, one message in it
     * doing so, so that one arriving there meanwhile is out as well.
     */
    private static boolean leftOut(MailThreads.Group thread, Set<String> excluded) {
        return thread.copies.stream().anyMatch(copy -> excluded.contains(copy.key()));
    }

    /** Adds a row's messages to the selection, or takes them out. */
    private void toggle(Row row) {
        boolean on = isSelected(row);
        for (Picked picked : row.picked()) {
            if (allSelected) {
                if (on) {
                    excluded.add(picked.key());
                } else {
                    excluded.remove(picked.key());
                }
            } else if (on) {
                selected.remove(picked.key());
            } else {
                selected.put(picked.key(), picked);
            }
        }
        if (allSelected && selectedCount() == 0) {
            allSelected = false;
            excluded.clear();
        }
        adapter.notifyDataSetChanged();
        updateSelectionUi();
    }

    /** Ends the selection and restores the bar. */
    public void exitSelection() {
        selected.clear();
        excluded.clear();
        allSelected = false;
        adapter.notifyDataSetChanged();
        updateSelectionUi();
    }

    /**
     * Selects all the query lets through, or clears when it already is.
     *
     * <p>A flag over the query, read whole only when the bar acts on it.
     */
    public void toggleSelectAll() {
        boolean all = allSelected && excluded.isEmpty();
        selected.clear();
        excluded.clear();
        allSelected = !all && layout.rows() > 0;
        adapter.notifyDataSetChanged();
        updateSelectionUi();
    }

    /**
     * Hands the selected messages over once read.
     *
     * <p>Picked messages as they are, a thread's and a select-all read from the
     * store off the main thread. By thread, all is what the rows shown hold:
     * a message arriving in one left out is left out too.
     */
    private void withSelection(Consumer<List<MailStore.StoredMessage>> act) {
        if (!allSelected) {
            List<Picked> picked = new ArrayList<>(selected.values());
            reads.execute(
                    () -> {
                        List<MailStore.StoredMessage> messages = new ArrayList<>();
                        for (Picked one : picked) {
                            MailStore.StoredMessage message =
                                    one.message() != null
                                            ? one.message()
                                            : store.message(one.at()[0], one.at()[1]);
                            if (message != null) {
                                messages.add(message);
                            }
                        }
                        hand(messages, act);
                    });
            return;
        }
        MailStore.Query listed = currentQuery;
        List<MailStore.StoredMessage> outbox = new ArrayList<>(layout.outbox);
        List<MailThreads.Group> threads = layout.threads;
        Set<String> left = new HashSet<>(excluded);
        reads.execute(
                () -> {
                    List<MailStore.StoredMessage> messages = new ArrayList<>(outbox);
                    if (listed != null) {
                        messages.addAll(store.all(listed));
                    }
                    messages.removeIf(message -> left.contains(keyOf(message)));
                    if (threads != null) {
                        Set<String> shown = new HashSet<>();
                        for (MailThreads.Group thread : threads) {
                            if (leftOut(thread, left)) {
                                continue;
                            }
                            for (MailThreads.Copy copy : thread.copies) {
                                shown.add(copy.key());
                            }
                        }
                        messages.removeIf(
                                message -> !message.pending() && !shown.contains(keyOf(message)));
                    }
                    hand(messages, act);
                });
    }

    /** Hands messages read over, unless there are none any more. */
    private void hand(
            List<MailStore.StoredMessage> messages, Consumer<List<MailStore.StoredMessage>> act) {
        host.postAlive(
                () -> {
                    if (messages.isEmpty()) {
                        exitSelection();
                    } else {
                        act.accept(Collections.unmodifiableList(messages));
                    }
                });
    }

    /**
     * The chrome during a selection: the count and select-all in the bar;
     * read, important and delete in the navigation's place.
     *
     * <p>Each toggle goes the way that changes something: read while any is
     * unread, important while any is not.
     */
    void updateSelectionUi() {
        if (host.screen != Panels.MAIL) {
            return;
        }
        if (!isSelectionMode()) {
            SelectionBar.ended(host, Panels.MAIL);
            return;
        }

        // NOTE: a selection of everything is read from the counts: unread
        // when the store counts any, and starring rather than reading every
        // flag back, the store counting the unread and not the starred.
        boolean anyUnread = allSelected && layout.unread > 0;
        boolean anyPlain = allSelected;
        for (Picked picked : selected.values()) {
            anyUnread |= !picked.seen();
            anyPlain |= !picked.flagged();
        }
        SelectionBar.show(
                host,
                selectedCount(),
                allSelected && excluded.isEmpty(),
                List.of(
                        new SelectionBar.Action(
                                anyUnread ? R.drawable.ic_check : R.drawable.ic_visibility_off,
                                anyUnread ? R.string.action_read : R.string.action_unread,
                                this::markSelected),
                        new SelectionBar.Action(
                                anyPlain ? R.drawable.ic_star : R.drawable.ic_star_filled,
                                anyPlain ? R.string.action_important : R.string.action_unimportant,
                                this::flagSelected),
                        new SelectionBar.Action(
                                R.drawable.ic_delete_bar,
                                R.string.action_delete,
                                this::deleteSelected)));
    }

    /** Marks the selection read, or unread when it all already is. */
    private void markSelected() {
        withSelection(
                messages -> {
                    boolean anyUnread = false;
                    for (MailStore.StoredMessage message : messages) {
                        anyUnread |= !message.seen() && !message.pending();
                    }
                    messageView.stageFlag(messages, Flags.Marker.SEEN, anyUnread, this::reload);
                });
    }

    /** Stars the selection, or unstars it when it all already is. */
    private void flagSelected() {
        withSelection(
                messages -> {
                    boolean anyPlain = false;
                    for (MailStore.StoredMessage message : messages) {
                        anyPlain |= !message.flagged() && !message.pending();
                    }
                    messageView.stageFlag(
                            messages, Flags.Marker.FLAGGED, anyPlain, this::reload);
                });
    }

    /** Asks, then stages the selection's deletion. */
    private void deleteSelected() {
        withSelection(messages -> messageView.confirmDelete(messages, this::exitSelection));
    }
}
