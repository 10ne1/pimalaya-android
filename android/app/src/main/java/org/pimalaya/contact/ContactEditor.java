package org.pimalaya.contact;

import android.app.AlertDialog;
import android.util.Log;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import java.util.stream.Collectors;
import org.json.JSONObject;
import org.pimalaya.R;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.LocalBook;
import org.pimalaya.account.MergedFilter;
import org.pimalaya.client.Addressbook;
import org.pimalaya.client.BodyReplaced;
import org.pimalaya.client.Card;
import org.pimalaya.client.CardIndex;
import org.pimalaya.client.CardsMerge;
import org.pimalaya.client.ConflictForm;
import org.pimalaya.client.ContactClient;
import org.pimalaya.client.ContactFields;
import org.pimalaya.pimdir.DefaultCollection;
import org.pimalaya.pimdir.PimdirCollections;
import org.pimalaya.pimdir.PimdirStorage;
import org.pimalaya.pimdir.PimdirSummary;
import org.pimalaya.ui.Host;
import org.pimalaya.ui.ItemBar;
import org.pimalaya.ui.ItemPage;
import org.pimalaya.ui.Panels;
import org.pimalaya.ui.Picker;

/**
 * The contact editor's flows over one working {@link EditSession}.
 *
 * <p>Opening a merged row, a conflict or a new card, merging, the addressbooks
 * dialog and saving ({@link ContactWriter}). The host keeps the screens and
 * chrome, reading the session through {@link #edit}.
 */
public final class ContactEditor implements ItemPage {
    private final Host host;
    private final ContactParts parts;
    private final ContactForm form;
    private final ItemBar bar;

    /** Rebuilds the contacts list from the store (staged edits included). */
    private final Runnable reloadList;

    /** The contact save fan-out over the working edit session. */
    private final ContactWriter writer;

    /** The contacts screen a merge leaves; it binds itself here when built. */
    ContactsList list;

    /** The editor's working state, replaced blank when it leaves. */
    private EditSession edit = new EditSession();

    /** An editor over the shared parts, drawing into {@code form}. */
    public ContactEditor(Host host, ContactParts parts, ContactForm form, Runnable reloadList) {
        this.host = host;
        this.parts = parts;
        this.form = form;
        this.bar =
                new ItemBar(
                        host,
                        host.findViewById(R.id.contact_save),
                        host.findViewById(R.id.contact_actions),
                        this);
        form.where = this::where;
        form.setOnRender(bar::draw);
        this.reloadList = reloadList;
        this.writer = new ContactWriter(host, parts, this, reloadList);
    }

    /**
     * The form's Address book section: the books the contact is in, or goes
     * to once saved; a tap ticks others ({@link #pickBooks}), never while a
     * conflict is resolved.
     */
    private ContactForm.Where where() {
        if (edit == null || edit.book == null) {
            return null;
        }
        List<BookEntry> books = targets();
        boolean choice = edit.card == null ? books.size() > 1 : !books.isEmpty();
        Runnable tap = choice && !edit.resolvingConflict ? this::pickBooks : null;

        // NOTE: a page settling something is on one card, its book alone.
        List<BookEntry> placed = edit.settles ? List.of() : placed();
        if (!placed.isEmpty()) {
            return new ContactForm.Where(
                    joined(placed, entry -> entry.book.name()),
                    joined(placed, entry -> entry.accountEmail),
                    tap);
        }
        boolean local = edit.pendingBookState != null || LocalBook.is(edit.accountEmail);
        return new ContactForm.Where(
                local ? host.getString(R.string.local_book) : edit.book.name(),
                local ? null : edit.accountEmail,
                tap);
    }

    /** What {@code books} read each, once, in their order. */
    private static String joined(List<BookEntry> books, Function<BookEntry, String> read) {
        return books.stream().map(read).distinct().collect(Collectors.joining(", "));
    }

    /** The books ticked for the open contact: picked, else where it stands. */
    List<BookEntry> placed() {
        List<BookEntry> books = targets();
        boolean[] checked = checked(books);
        List<BookEntry> placed = new ArrayList<>();
        for (int index = 0; index < checked.length; index++) {
            if (checked[index]) {
                placed.add(books.get(index));
            }
        }
        return placed;
    }

    private boolean[] checked(List<BookEntry> books) {
        if (edit.card != null || edit.pendingBookState != null) {
            return ContactMerge.checked(books, edit.replicas, edit.pendingBookState);
        }
        boolean[] checked = new boolean[books.size()];
        for (int index = 0; index < checked.length; index++) {
            checked[index] = books.get(index).book.url().equals(edit.book.url());
        }
        return checked;
    }

    /** The books a contact may go to: subscribed, the local one aside. */
    private List<BookEntry> targets() {
        List<BookEntry> books = new ArrayList<>();
        for (BookEntry entry : parts.cards().loadSubscribedAddressbooks()) {
            if (!LocalBook.is(entry.accountEmail)) {
                books.add(entry);
            }
        }
        return books;
    }

    /** The page's bar, which asks before the page is left. */
    public ItemBar bar() {
        return bar;
    }

    /**
     * Whether the page is on a stored contact and nothing else: one being
     * created is not stored, and a conflict or a merge is settled first.
     */
    @Override
    public boolean deletable() {
        return edit.card != null && !edit.settles;
    }

    @Override
    public boolean extensible() {
        return true;
    }

    @Override
    public boolean writable() {
        return true;
    }

    @Override
    public boolean settled() {
        return form.conflictResolved();
    }

    @Override
    public boolean savable() {
        return edit.settles || edit.booksMoved || form.touched();
    }

    /** A save a sync made stale is an edit only the page holds. */
    @Override
    public boolean unsaved() {
        return edit.over != null || edit.booksMoved || form.touched();
    }

    @Override
    public void addField() {
        form.addField();
    }

    /** Asks, then deletes the contact as the list's selection does. */
    @Override
    public void delete() {
        List<Entry> replicas = new ArrayList<>(edit.replicas);
        new AlertDialog.Builder(host)
                .setMessage(R.string.contact_delete_confirm)
                .setPositiveButton(
                        R.string.contact_delete,
                        (dialog, which) -> {
                            parts.stageDelete(replicas);
                            close();
                        })
                .setNegativeButton(android.R.string.cancel, null)
                .show();
    }

    /** The current session, replaced on every open and on leaving. */
    public EditSession edit() {
        return edit;
    }

    /** The edit form the session renders into. */
    ContactForm form() {
        return form;
    }

    /**
     * Opens a merged row: one form for the whole contact (docs/merged-view.md).
     *
     * <p>The union of the replicas' documents, with chips where they diverge;
     * saving fans the form out onto every replica.
     */
    public void openGroup(Group group) {
        if (group.conflicted()) {
            openConflict(group);
        } else {
            openMerged(group.replicas);
        }
    }

    /**
     * Opens the resolution form on a both-sides-edited conflict.
     *
     * <p>The bridge three-way merges base, local and captured remote (newer by
     * REV pre-filled, both as chips). Nothing colliding resolves at once.
     */
    private void openConflict(Group group) {
        Entry replica = null;
        for (Entry entry : group.replicas) {
            if (entry.conflicted) {
                replica = entry;
                break;
            }
        }
        if (replica == null) {
            openMerged(group.replicas);
            return;
        }

        String handle =
                PimdirStorage.rowHandle(replica.card().uri(), replica.id);
        JSONObject bodies;
        java.util.List<String> resolves;
        ConflictForm resolution;
        try {
            bodies = new PimdirStorage(parts.pimdir()).loadConflict(replica.book.url(), handle);
            if (bodies == null) {
                // NOTE: flagged but its remote is not captured yet (the
                // capturing sync has not run); it opens plainly, and its save
                // is refused, naming the unread body, until the hydrate lands
                // it: no resolution settles a body nobody read (SYNC §7).
                openMerged(group.replicas);
                return;
            }
            resolves = PimdirStorage.resolvesOf(bodies);
            resolution =
                    ContactClient.mergeConflictForm(
                            bodies.optString("base"),
                            bodies.optString("local"),
                            bodies.optString("remote"));
        } catch (Exception error) {
            host.showError(error, R.string.contact_open_failed);
            return;
        }

        if (resolution.resolved()) {
            // NOTE: the toast is the tap's only visible outcome; without it
            // the vanishing conflict flag reads as a bug.
            try {
                new ContactStager(parts.pimdir(), parts.clients())
                        .resolve(
                                replica.book.url(),
                                handle,
                                resolution.vcard(),
                                resolves);
            } catch (Exception error) {
                host.showError(error, R.string.save_failed);
                return;
            }
            host.toast(host.getString(R.string.conflict_auto_resolved));
            reloadList.run();
            return;
        }

        edit = new EditSession();
        edit.book = replica.book;
        edit.accountEmail = replica.accountEmail;
        edit.card = replica.card();
        edit.replicas = new ArrayList<>(java.util.Collections.singletonList(replica));
        edit.resolvingConflict = true;
        edit.settles = true;
        edit.vcard = resolution.vcard();
        edit.resolves = resolves;

        form.load(resolution.model(), resolution.alternatives(), resolution.changed());
        host.show(Panels.CONTACT);
    }

    /**
     * Opens the merge of a kept change with the one the staying book holds,
     * their collisions as choices, in the form conflicts open in.
     *
     * <p>Saved as an ordinary edit of that book, which nothing yet holds in
     * conflict: the book the change came from is left as it was, for the
     * person to take the contact out of again once settled.
     */
    void openKeepConflict(PimdirContacts.KeepCollision collision) {
        Entry replica = null;
        for (Entry entry : edit.replicas) {
            if (entry.book.url().equals(collision.collection())) {
                replica = entry;
                break;
            }
        }
        if (replica == null) {
            host.toast(host.getString(R.string.save_failed));
            return;
        }

        ConflictForm resolution = collision.form();
        edit = new EditSession();
        edit.book = replica.book;
        edit.accountEmail = replica.accountEmail;
        edit.card = replica.card();
        edit.replicas = new ArrayList<>(java.util.Collections.singletonList(replica));
        edit.settles = true;

        form.load(resolution.model(), resolution.alternatives(), resolution.changed());
        host.show(Panels.CONTACT);
        host.toast(host.getString(R.string.contact_unsent_merge));
    }

    /**
     * Opens the merge of a save a sync made stale with what the sync left,
     * their collisions as choices, in the form conflicts open in.
     *
     * <p>Nothing was written: the form's save is an ordinary edit made over
     * the body the merge was made onto ({@link EditSession#over}), merged
     * again should another sync replace it meanwhile.
     */
    void openStale(PimdirContacts.StaleCollision collision) {
        Entry replica = null;
        for (Entry entry : edit.replicas) {
            if (entry.book.url().equals(collision.collection())
                    && entry.id.equals(collision.linkId())) {
                replica = entry;
                break;
            }
        }
        if (replica == null) {
            host.toast(host.getString(R.string.save_failed));
            return;
        }

        ConflictForm resolution = collision.form();
        edit = new EditSession();
        edit.book = replica.book;
        edit.accountEmail = replica.accountEmail;
        edit.card = replica.card();
        edit.replicas = new ArrayList<>(java.util.Collections.singletonList(replica));
        edit.settles = true;
        edit.vcard = resolution.vcard();
        edit.over = collision.object();
        edit.overBody = collision.body();

        form.load(resolution.model(), resolution.alternatives(), resolution.changed());
        host.show(Panels.CONTACT);
    }

    /**
     * Starts a new contact in the default book of the account in view.
     *
     * <p>Asks only when there is none ({@link DefaultCollection}). With no
     * account it goes in the hidden local book, never offered as a target.
     */
    public void addContact(MergedFilter shown) {
        Map<String, BookEntry> byUrl = new HashMap<>();
        BookEntry local = null;
        for (BookEntry entry : parts.cards().loadSubscribedAddressbooks()) {
            if (LocalBook.is(entry.accountEmail)) {
                local = entry;
            } else {
                byUrl.put(entry.book.url(), entry);
            }
        }

        if (byUrl.isEmpty()) {
            if (local != null) {
                openNewContact(local.book, local.accountEmail);
            }
            return;
        }

        List<PimdirCollections.Stored> books = new ArrayList<>();
        for (PimdirCollections.Stored book :
                parts.cards().subscribedBooks(new PimdirCollections(parts.pimdir(), host))) {
            if (byUrl.containsKey(book.id)) {
                books.add(book);
            }
        }
        DefaultCollection.Choice choice =
                DefaultCollection.choice(host, PimdirSummary.CONTACT, books, shown::accepts);
        if (choice.direct != null) {
            openNewContact(byUrl.get(choice.direct.id).book, choice.direct.accountEmail);
            return;
        }
        if (choice.offered.isEmpty()) {
            host.toast(host.getString(R.string.contacts_no_book));
            return;
        }
        Picker.one(
                host,
                R.string.save_target_title,
                choice.offered,
                collection -> host.ui.twoLine(collection.name, collection.accountEmail),
                picked -> openNewContact(byUrl.get(picked.id).book, picked.accountEmail));
    }

    /** An addressbook as the dialogs name it, over its account. */
    CharSequence bookLabel(BookEntry entry) {
        return host.ui.twoLine(entry.book.name(), entry.accountEmail);
    }

    /**
     * Stages a copied card into the target addressbook, copied from the
     * placements {@code from} names ({@link PimdirContacts#copy}).
     */
    void createCopy(
            BookEntry target,
            AccountEntry account,
            String id,
            String vcard,
            Map<String, String> from) {
        parts.contacts().copy(target.book.url(), new Card(id, null, null, vcard), from);
    }

    /** The survivor chooser over any replica list, then the merge. */
    void mergeReplicas(List<Entry> replicas) {
        if (parts.pool().distinctRefs(replicas).size() < 2) {
            return;
        }

        List<Entry> candidates = ContactMerge.candidates(replicas);
        if (candidates.size() == 1) {
            performMerge(replicas, candidates.get(0));
            return;
        }

        Picker.one(
                host,
                R.string.merge_target_title,
                candidates,
                entry -> host.ui.twoLine(entry.book.name(), entry.accountEmail),
                survivor -> performMerge(replicas, survivor));
    }

    /**
     * Merges into the survivor: absorbed when all cards agree, else the form.
     */
    private void performMerge(List<Entry> replicas, Entry survivor) {
        if (ContactMerge.identical(replicas)) {
            mergeDirect(replicas, survivor);
        } else {
            openMergeForm(replicas, survivor);
        }
    }

    /** Absorbs identical cards into the survivor, no form needed. */
    private void mergeDirect(List<Entry> replicas, Entry survivor) {
        list.exitSelection();

        // NOTE: each removal made over the body it was read as, all or none.
        try {
            parts.contacts().mergeOver(
                    survivor,
                    null,
                    ContactMerge.doomed(replicas, survivor, parts.pool()::replicaRef));
        } catch (BodyReplaced replaced) {
            host.toast(host.getString(R.string.changed_meanwhile));
            reloadList.run();
            return;
        }

        host.toast(host.getString(R.string.merge_done));
        reloadList.run();
    }

    /** Opens the merge form with a surviving replica armed. */
    private void openMergeForm(List<Entry> replicas, Entry survivor) {
        list.exitSelection();
        openMerged(replicas, survivor);
    }

    /** Opens the edit form on a fresh card in the target addressbook. */
    private void openNewContact(Addressbook book, String accountEmail) {
        edit = new EditSession();
        edit.book = book;
        edit.accountEmail = accountEmail;
        edit.vcard = newVcard();

        form.load(null, null, null);
        host.show(Panels.CONTACT);
    }

    /**
     * Opens the edit form on a merged contact; false when unreadable.
     *
     * <p>The single document when replicas agree, their union with chips when
     * they diverge. Saving stages the form onto every replica.
     */
    boolean openMerged(List<Entry> replicas) {
        return openMerged(replicas, null);
    }

    /** The same, its save keeping {@code survivor} alone when not null. */
    private boolean openMerged(List<Entry> replicas, Entry survivor) {
        Entry primary = replicas.get(0);
        edit = new EditSession();
        edit.book = primary.book;
        edit.accountEmail = primary.accountEmail;
        edit.card = primary.card();
        edit.replicas = new ArrayList<>(replicas);
        edit.mergeSurvivor = survivor;
        edit.settles = survivor != null;

        List<String> docs = ContactMerge.documents(replicas);

        ContactFields model;
        Map<String, List<String>> alternatives = null;
        List<String> changed = null;
        try {
            if (docs.size() == 1) {
                edit.vcard = primary.card().vcard();
                model = ContactClient.projectCard(primary.card().vcard());
            } else {
                CardsMerge merged = ContactClient.mergeCards(docs);
                edit.vcard = merged.vcard();
                model = merged.model();
                alternatives = merged.alternatives();
                // NOTE: a non-null changed set turns on the form's
                // conflict mode: only the disagreeing fields show.
                changed = merged.changed();
            }
        } catch (Exception error) {
            host.showError(error, R.string.contact_open_failed);
            return false;
        }


        form.load(model, alternatives, changed);
        host.show(Panels.CONTACT);
        return true;
    }

    /** Leaves the page by its back, asking first when something changed. */
    public void leave() {
        bar.leave(this::close);
    }

    /**
     * Leaves the editor without saving; an unsaved merge is abandoned.
     *
     * <p>The list still reloads: the addressbooks dialog stages changes.
     */
    private void close() {
        edit = new EditSession();
        reloadList.run();
        host.show(Panels.CONTACTS);
    }

    /**
     * The open contact's addressbooks dialog: checked means placed there.
     *
     * <p>Unchecking all leaves a stored one in the hidden local book, which is
     * not listed; a new one goes to one at least. The desired state applies on
     * SAVE: memberships on account-level backends, UID-sharing copies
     * elsewhere, removals or deletes on uncheck.
     */
    private void pickBooks() {
        boolean created = edit.card == null;
        if (!created && edit.replicas.isEmpty()) {
            return;
        }
        List<BookEntry> books = targets();
        Picker.several(
                host,
                R.string.manage_books_title,
                books,
                checked(books),
                !created,
                this::bookLabel,
                checked -> {
                    edit.pendingBookState = ContactMerge.pending(books, checked);
                    // NOTE: a new contact's books alone are nothing to save.
                    edit.booksMoved =
                            !created
                                    && !java.util.Arrays.equals(
                                            checked,
                                            ContactMerge.checked(books, edit.replicas, null));
                    form.refresh();
                });
    }

    /**
     * Stages the edited contact ({@link ContactWriter}), back to the list.
     *
     * <p>The form applies to every replica's document (docs/merged-view.md).
     */
    @Override
    public void save() {
        writer.save();
    }

    private static String newVcard() {
        return "BEGIN:VCARD\r\nVERSION:3.0\r\nUID:" + UUID.randomUUID() + "\r\nEND:VCARD\r\n";
    }

    /**
     * The bridge's index of a vCard for one-off lookups; empty if unparsable.
     *
     * <p>Hot paths read the same index from the store's columns.
     */
    CardIndex cardIndex(String vcard) {
        try {
            return ContactClient.indexCard(vcard);
        } catch (Exception error) {
            Log.w("pimalaya", "card index failed", error);
            return new CardIndex("", List.of(), "", "", "", "", "", "", null, "");
        }
    }
}
