package org.pimalaya.mail;

import android.content.Context;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;
import org.pimalaya.account.AccountActivation;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.account.PimDomain;
import org.pimalaya.client.Account;
import org.pimalaya.client.Protocol;

/**
 * Which mailbox the background fill lists next, a chunk at a time.
 *
 * <p>Every mailbox never listed first, so the account's first chunks all land
 * before any fill chunk; then the list reaches the most recent floor, so that
 * mailbox fills first, as a k-way merge draws. A chunk is {@link
 * MailEngine#FILL_CHUNK} messages, never a time span; account-wide steps
 * (Gmail, JMAP) are not filled. Once all are whole, a Graph account's still
 * holding no delta link have it made ({@link MailEngine#fill}), so no pass the
 * user waits on walks them.
 */
public final class MailFill {
    private MailFill() {}

    /**
     * The mailbox the fill lists next, null once all are whole within bound.
     *
     * <p>A mailbox never listed first, the inbox and the sent mail before the
     * others; then the inbox and the sent mail, then the others, each by the
     * most recent floor.
     */
    static MailStore.Edge next(List<MailStore.Edge> edges) {
        MailStore.Edge never = first(edges, edge -> !edge.listed);
        if (never != null) {
            return never;
        }
        MailStore.Edge first = deepest(edges, true);
        return first != null ? first : deepest(edges, false);
    }

    /** The first mailbox {@code wanted}, the inbox then the sent mail ahead. */
    private static MailStore.Edge first(
            List<MailStore.Edge> edges, Predicate<MailStore.Edge> wanted) {
        for (String role : new String[] {"inbox", "sent", null}) {
            for (MailStore.Edge edge : edges) {
                boolean kind = role == null ? !isLeading(edge.role) : role.equals(edge.role);
                if (kind && wanted.test(edge)) {
                    return edge;
                }
            }
        }
        return null;
    }

    /** The listed mailbox holding the most recent floor, of a kind. */
    private static MailStore.Edge deepest(List<MailStore.Edge> edges, boolean leading) {
        MailStore.Edge best = null;
        for (MailStore.Edge edge : edges) {
            if (leading != isLeading(edge.role) || !edge.listed || edge.limit == null) {
                continue;
            }
            if (best == null || edge.limit.compareTo(best.limit) > 0) {
                best = edge;
            }
        }
        return best;
    }

    private static boolean isLeading(String role) {
        return "inbox".equals(role) || "sent".equals(role);
    }

    /**
     * An account's mailboxes the fill lists and how far their chunks reached,
     * read afresh from the store.
     *
     * <p>An account that is off syncs nothing, the background fill included,
     * nor does a mailbox the filter unticks, but for the trash, which Deleted
     * items shows; one stepped through account-wide (Gmail) holds what its
     * steps brought.
     */
    static List<MailStore.Edge> edges(Context context, MailStore mail, String accountEmail) {
        MergedFilter filter = MergedFilter.of(context, PimDomain.MAIL);
        List<MailStore.Edge> edges = mail.edges();
        edges.removeIf(
                edge ->
                        !edge.accountEmail.equals(accountEmail)
                                || edge.allMail
                                || !(filter.chosen(edge.collection) || "trash".equals(edge.role))
                                || !AccountActivation.enabled(context, edge.accountEmail));
        return edges;
    }

    /** How a fill queue ended. */
    public enum Step {
        /** Not allowed now (background, metered, another sync): resumed later. */
        PAUSED,
        /** Every mailbox is whole within its bound, its link made. */
        DONE,
        /** A chunk failed: stopped, resumed later. */
        FAILED,
    }

    /**
     * One account's listing queue, which its listing jobs take from as each
     * is free (Older mail fills in behind).
     *
     * <p>A mailbox under way is never taken twice, and goes back in the queue
     * once its chunk is written, read afresh from the store's floors; a
     * failed chunk stops the queue. Nothing is held but store coverage, so a
     * stopped fill resumes from the floors reached.
     */
    public static final class Queue {
        private final Context context;
        private final MailStore mail;
        private final String accountEmail;

        /** Whether a listing hands no checkpoint, so the fill makes it. */
        private final boolean links;

        /** The mailboxes a job holds, by collection. */
        private final Set<String> busy = new HashSet<>();

        private boolean failed;

        /** The queue of one account's mailboxes, on {@code server}. */
        public Queue(Context context, MailStore mail, String accountEmail, Account server) {
            this.context = context;
            this.mail = mail;
            this.accountEmail = accountEmail;
            this.links = server.info().protocol() == Protocol.GRAPH;
        }

        /**
         * The mailbox a free job lists next, null once there is none for it:
         * the fill paused or failed, every other mailbox under way or whole.
         *
         * @param allowed whether the fill may go on now: foreground,
         *     unmetered, no other sync
         */
        public synchronized MailStore.Edge take(boolean allowed) {
            if (failed || !allowed) {
                return null;
            }
            List<MailStore.Edge> edges = edges(context, mail, accountEmail);
            edges.removeIf(edge -> busy.contains(edge.collection));
            MailStore.Edge edge = due(edges);
            if (edge != null) {
                busy.add(edge.collection);
            }
            return edge;
        }

        /** A job's mailbox is back, its chunk written or failed. */
        public synchronized void done(String collection, boolean landed) {
            busy.remove(collection);
            if (!landed) {
                failed = true;
            }
        }

        /**
         * How the queue ended, once its jobs are done.
         *
         * @param allowed whether the fill may go on now, as {@link #take}
         */
        public synchronized Step outcome(boolean allowed) {
            if (failed) {
                return Step.FAILED;
            }
            if (!allowed) {
                return Step.PAUSED;
            }
            return due(edges(context, mail, accountEmail)) == null ? Step.DONE : Step.PAUSED;
        }

        /** The mailbox to list next, else to make the link of. */
        private MailStore.Edge due(List<MailStore.Edge> edges) {
            MailStore.Edge edge = next(edges);
            if (edge != null || !links) {
                return edge;
            }
            return first(edges, whole -> !mail.checkpointed(whole.collection));
        }
    }
}
