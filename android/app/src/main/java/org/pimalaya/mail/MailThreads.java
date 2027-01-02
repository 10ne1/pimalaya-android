package org.pimalaya.mail;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * The mail list's messages by thread, and a thread's as a tree.
 *
 * <p>What is in one thread is the search index's answer, joined on every id
 * the messages name ({@code References}, {@code In-Reply-To}); this groups and
 * orders it. Two accounts' copies of one thread are two threads.
 */
final class MailThreads {
    private static final String KEY = "by_thread";

    private MailThreads() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("mail-list", Context.MODE_PRIVATE);
    }

    /** Whether the list shows one row per thread; on until turned off. */
    static boolean on(Context context) {
        return prefs(context).getBoolean(KEY, true);
    }

    /** Groups the list by thread, or shows each message alone. */
    static void setOn(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY, on).apply();
    }

    /** One listed message: where it is, its day (null undated), its marks. */
    record Copy(
            String account,
            String collection,
            String id,
            String day,
            boolean seen,
            boolean flagged,
            boolean attachment) {
        /** What the copy is known by, across accounts. */
        String key() {
            return keyOf(collection, id);
        }
    }

    /** What a message is known by, across accounts. */
    static String keyOf(String collection, String id) {
        return collection + "/" + id;
    }

    /** One row of the list: a thread's listed messages, newest first. */
    static final class Group {
        final List<Copy> copies = new ArrayList<>();

        /** The newest message, whose sender and date the row shows. */
        Copy newest() {
            return copies.get(0);
        }

        /** The oldest listed, whose subject the row shows. */
        Copy oldest() {
            return copies.get(copies.size() - 1);
        }

        /** How many messages, one filed in two mailboxes counted once. */
        int messages() {
            Set<String> ids = new HashSet<>();
            for (Copy copy : copies) {
                ids.add(copy.id());
            }
            return ids.size();
        }

        boolean unread() {
            return copies.stream().anyMatch(copy -> !copy.seen());
        }

        boolean flagged() {
            return copies.stream().anyMatch(Copy::flagged);
        }

        boolean attachment() {
            return copies.stream().anyMatch(Copy::attachment);
        }
    }

    /**
     * {@code copies}, newest first, grouped by account and thread, each group
     * where its newest message stood.
     */
    static List<Group> grouped(List<Copy> copies, Map<String, String> threads) {
        Map<String, Group> groups = new LinkedHashMap<>();
        for (Copy copy : copies) {
            String thread = copy.account() + "\n" + threads.getOrDefault(copy.id(), copy.id());
            groups.computeIfAbsent(thread, key -> new Group()).copies.add(copy);
        }
        return new ArrayList<>(groups.values());
    }

    /** How many groups fall on each day, by their newest message. */
    static List<MailStore.Day> days(List<Group> groups) {
        List<MailStore.Day> days = new ArrayList<>();
        String day = null;
        long count = 0;
        for (Group group : groups) {
            String on = group.newest().day();
            if (count > 0 && !java.util.Objects.equals(on, day)) {
                days.add(new MailStore.Day(day, count));
                count = 0;
            }
            day = on;
            count++;
        }
        if (count > 0) {
            days.add(new MailStore.Day(day, count));
        }
        return days;
    }

    /** One message of a thread: its id, the ids it names, its parent last. */
    record Node(String id, List<String> names, long stamp) {}

    /** A message's place in the tree: how many replies deep it is. */
    record Place(Node node, String parent, int depth) {}

    /**
     * {@code nodes} in reading order: each under the nearest message it names
     * that is there, the replies to one by date, as the threads' starts are.
     */
    static List<Place> tree(List<Node> nodes) {
        List<Node> dated = new ArrayList<>(nodes);
        dated.sort(java.util.Comparator.comparingLong(Node::stamp).thenComparing(Node::id));
        Map<String, Node> held = new HashMap<>();
        for (Node node : dated) {
            held.put(node.id(), node);
        }
        Map<String, String> parents = new HashMap<>();
        Map<String, List<Node>> replies = new HashMap<>();
        for (Node node : dated) {
            String parent = null;
            for (int at = node.names().size() - 1; at >= 0 && parent == null; at--) {
                String named = node.names().get(at);
                if (held.containsKey(named) && !under(named, node.id(), parents)) {
                    parent = named;
                }
            }
            if (parent != null) {
                parents.put(node.id(), parent);
            }
            replies.computeIfAbsent(parent, key -> new ArrayList<>()).add(node);
        }
        List<Place> places = new ArrayList<>();
        java.util.ArrayDeque<Place> next = new java.util.ArrayDeque<>();
        push(next, replies.get(null), null, 0);
        while (!next.isEmpty()) {
            Place place = next.pop();
            places.add(place);
            push(next, replies.get(place.node().id()), place.node().id(), place.depth() + 1);
        }
        return places;
    }

    private static void push(
            java.util.ArrayDeque<Place> next, List<Node> nodes, String parent, int depth) {
        for (int at = nodes == null ? -1 : nodes.size() - 1; at >= 0; at--) {
            next.push(new Place(nodes.get(at), parent, depth));
        }
    }

    /** Whether {@code id} is {@code above} or answers it, at any depth. */
    private static boolean under(String id, String above, Map<String, String> parents) {
        for (String at = id; at != null; at = parents.get(at)) {
            if (at.equals(above)) {
                return true;
            }
        }
        return false;
    }

    /** A subject without what a reply or a forward puts before it. */
    static String bare(String subject) {
        String bare = subject.trim();
        while (true) {
            java.util.regex.Matcher marked = MARK.matcher(bare);
            if (!marked.find()) {
                return bare;
            }
            bare = bare.substring(marked.end());
        }
    }

    private static final java.util.regex.Pattern MARK =
            java.util.regex.Pattern.compile("^(?i:re|fwd|fw|tr|aw|wg)\\s*:\\s*");
}
