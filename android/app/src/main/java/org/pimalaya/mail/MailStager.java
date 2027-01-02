package org.pimalaya.mail;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.pimalaya.client.Clients;
import org.pimalaya.client.Flags;
import org.pimalaya.pimdir.PimdirAccount;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.pimdir.PimdirIndexDb;
import org.pimalaya.pimdir.PimdirStorage;
import org.pimalaya.pimdir.Stager;

import java.util.List;

/**
 * The mail driver that only stages: markers and deletions, told to the list.
 */
public final class MailStager extends Stager {
    /** The store, read by stagings and told of each write. */
    private final PimdirDb pimdir;

    /** A stage-only mail driver over the store. */
    public MailStager(PimdirDb pimdir, Clients clients) {
        super(pimdir, clients);
        this.pimdir = pimdir;
    }

    /** The app's context, for what the account keeps beside the store. */
    Context context() {
        return pimdir.context();
    }

    /**
     * Has the search index take in a body stored outside a pass: what it names
     * may join it to a thread.
     */
    void indexSoon() {
        PimdirIndexDb index = pimdir.index();
        if (index != null) {
            index.refreshSoon();
        }
    }

    MailStore mail() {
        if (mail == null) {
            mail = new MailStore(pimdir.context(), pimdir);
        }
        return mail;
    }

    private MailStore mail;

    @Override
    protected void applied(JSONArray effects) {
        applied(pimdir, effects);
    }

    /** Tells a listening list that a write landed, page by page. */
    static void applied(PimdirDb pimdir, JSONArray effects) {
        Runnable listener = MailState.of(pimdir.context()).onWrite;
        if (listener != null && effects.length() > 0) {
            listener.run();
        }
    }

    /**
     * Stages one marker added or removed; the next sync pushes the change.
     *
     * <p>On an account listed account-wide, a message in several mailboxes is
     * one with one set of markers, so each of its copies here takes it: one
     * left unread would show the message unread, and take the read one's place
     * in a mailbox both were moved to. All Mail, which no list shows, waits for
     * the sync.
     */
    public void stageFlag(MailStore.StoredMessage message, Flags.Marker flag, boolean add)
            throws JSONException {
        String handle = offline.handleFor(message.collection, message.id);
        stageMarker(message, handle, flag, add);
        String accountId = PimdirAccount.accountIdOf(message.collection);
        if (!MailPolicy.accountWide(context(), accountId)) {
            return;
        }
        for (String holder :
                offline.liveElsewhere(
                        message.collection, handle, List.of(MailStore.allMailOf(accountId)))) {
            Flags held = mail().knownFlagsOf(holder, message.id);
            if (held != null && held.has(flag) != add) {
                mutateFlags(holder, handle, held.with(flag, add), held);
            }
        }
    }

    /**
     * Stages one marker changed on the set the store holds, stated as the
     * change's base, so the engine applies the change alone and a marker a
     * sync landed since survives (SYNC §7). A set nobody read has no base:
     * the staged set replaces it whole.
     */
    private void stageMarker(
            MailStore.StoredMessage message, String handle, Flags.Marker flag, boolean add)
            throws JSONException {
        Flags read = mail().knownFlagsOf(message.collection, message.id);
        Flags held = read == null ? Flags.none() : read;
        mutateFlags(message.collection, handle, held.with(flag, add), read);
    }

    /**
     * Stages one message's move into the {@code target} collection.
     *
     * <p>One moved here before and not sent yet moves from where its server
     * has it, or goes back there, its markers kept. On an account listed
     * account-wide it goes back to every mailbox it was deleted from: it is one
     * message, and a removal left behind would be sent, and take it along.
     */
    public void stageMove(MailStore.StoredMessage message, String target) throws JSONException {
        mail().policy().forgetErased(message.collection, message.id);
        Flags marked = mail().knownFlagsOf(message.collection, message.id);
        String[] from;
        List<String[]> copies = List.of();
        boolean back = false;
        synchronized (locks.store) {
            from = offline.takeBack(message.collection, message.id);
            if (from != null && accountWide(from[0])) {
                copies = offline.removedElsewhere(from[0], from[1]);
            }
            if (from != null) {
                back = from[0].equals(target);
                for (String[] copy : copies) {
                    back |= copy[0].equals(target);
                }
            }
            if (back) {
                for (String[] copy : copies) {
                    offline.putBack(copy, from[1]);
                }
            }
            // NOTE: one opened by an earlier version held its body beside a
            // base naming none.
            mail().baseBody(message.collection, message.id);
        }
        if (from == null) {
            giveWay(message, target);
            mutateMove(
                    message.collection, offline.handleFor(message.collection, message.id), target);
            return;
        }
        if (marked != null) {
            mutateFlags(from[0], from[1], marked);
        }
        if (!back) {
            mutateMove(from[0], from[1], target);
            return;
        }
        for (String[] copy : copies) {
            if (marked != null) {
                mutateFlags(copy[0], from[1], marked);
            }
        }
    }

    /**
     * Drops the row of a move {@code target}'s server took and has not listed,
     * before another message under its key moves there, or its other copy. The
     * next listing names what the target holds by the server's ids; of two rows
     * under one key, it would leave one that nothing lands.
     */
    private void giveWay(MailStore.StoredMessage message, String target) {
        synchronized (locks.store) {
            if (accountWide(message.collection) && offline.isDelivered(target, message.id)) {
                offline.withdrawCreate(target, message.id);
            }
        }
    }

    /** Whether a collection's account is listed account-wide. */
    private boolean accountWide(String collection) {
        return MailPolicy.accountWide(context(), PimdirAccount.accountIdOf(collection));
    }

    /** Stages one message's copy into the {@code target} collection. */
    public void stageCopy(MailStore.StoredMessage message, String target) throws JSONException {
        mutateCopy(message.collection, offline.handleFor(message.collection, message.id), target);
    }

    /** What deleting one message staged, which its row and toast say. */
    public enum Deletion {
        /** A submission withdrawn, with the sent copy staged beside it. */
        WITHDRAWN,
        /** Moved into the account's trash. */
        MOVED,
        /** Marked {@code \Deleted} in place, the row staying. */
        MARKED,
        /** Removed from the trash, a delete for good. */
        ERASED
    }

    /**
     * Stages one message's deletion, as its account allows.
     *
     * <p>Outgoing: its submission and sent copy are withdrawn. Outside the
     * trash it moves there, inside it goes for good; with no trash or no
     * UIDPLUS it is marked {@code \Deleted}.
     */
    public Deletion stageDelete(MailStore.StoredMessage message) throws JSONException {
        if (message.pending()) {
            mail().outbox().withdraw(message.queued.id());
            String sent = mail().sentOf(message.accountEmail);
            if (sent != null && offline.isPendingCreate(sent, message.id)) {
                mutateRemove(sent, PimdirStorage.provisionalOf(message.id));
            }
            return Deletion.WITHDRAWN;
        }

        String handle = offline.handleFor(message.collection, message.id);
        String trash = mail().policy().trashOf(message.accountEmail);
        if (!trash.isEmpty() && !trash.equals(message.mailbox)) {
            String target = mail().collectionOf(message.accountEmail, trash);
            if (goesThere(message, handle, target)) {
                mutateRemove(message.collection, handle);
            } else {
                stageMove(message, target);
            }
            return Deletion.MOVED;
        }
        if (!trash.isEmpty() && mail().policy().expungesOne(message.accountEmail)) {
            // NOTE: before the removal, which a pass may push at once.
            if (MailPolicy.keepsAllMail(
                    context(), PimdirAccount.accountIdOf(message.collection))) {
                mail().policy().markErased(message.collection, message.id);
            }
            stageErase(message, handle);
            return Deletion.ERASED;
        }
        stageMarker(message, handle, Flags.Marker.DELETED, true);
        return Deletion.MARKED;
    }

    /**
     * Whether this message is in {@code target} already or on its way there from
     * another mailbox, on an account listed account-wide, where its copies are
     * one message: it only leaves this one. A second move would take the place
     * of one not sent, its markers lost.
     */
    private boolean goesThere(
            MailStore.StoredMessage message, String handle, String target) {
        if (!accountWide(message.collection)) {
            return false;
        }
        if (offline.liveElsewhere(message.collection, handle, List.of()).contains(target)) {
            return true;
        }
        if (!offline.isPendingCreate(target, message.id)) {
            return false;
        }
        String[] from = offline.moveSourceOf(target, message.id);
        return from != null
                && handle.equals(from[1])
                && !from[0].equals(message.collection);
    }

    /**
     * Stages a permanent delete from the trash.
     *
     * <p>On an account listed account-wide, erasing an unpushed move to the
     * trash also stages the removal in every other mailbox holding that handle
     * live, so the message leaves the phone at once and the push destroys it
     * rather than detaching it. Each is an erase where an account keeps all
     * mail, by the key its own mailbox holds the message under, one it was
     * deleted from after the move included: left a plain removal, it would put
     * the message in the trash, where the erase lets it be.
     */
    private void stageErase(MailStore.StoredMessage message, String handle) throws JSONException {
        String accountId = PimdirAccount.accountIdOf(message.collection);
        if (!MailPolicy.accountWide(context(), accountId)) {
            mutateRemove(message.collection, handle);
            return;
        }
        offline.atomically(
                () -> {
                    String[] from = offline.moveSourceOf(message.collection, message.id);
                    boolean unpushed =
                            from != null
                                    && offline.isPendingCreate(message.collection, message.id)
                                    && !offline.isDelivered(message.collection, message.id);
                    mutateRemove(message.collection, handle);
                    if (!unpushed) {
                        return;
                    }
                    List<String> others =
                            offline.liveElsewhere(
                                    from[0], from[1], List.of(MailStore.allMailOf(accountId)));
                    if (MailPolicy.keepsAllMail(context(), accountId)) {
                        markErased(from[0], from[1]);
                        for (String holder : others) {
                            markErased(holder, from[1]);
                        }
                        for (String[] copy : offline.removedElsewhere(from[0], from[1])) {
                            for (PimdirStorage.Removal removal : offline.removals(copy[0])) {
                                if (removal.linkId.equals(copy[1]) && removal.target == null) {
                                    mail().policy().markErased(copy[0], copy[1]);
                                }
                            }
                        }
                    }
                    for (String holder : others) {
                        mutateRemove(holder, from[1]);
                    }
                });
    }

    /** Remembers the erase of the message a mailbox binds to {@code handle}. */
    private void markErased(String collection, String handle) {
        String[] bound = offline.bound(collection, List.of(handle)).get(handle);
        if (bound != null) {
            mail().policy().markErased(collection, bound[0]);
        }
    }
}
