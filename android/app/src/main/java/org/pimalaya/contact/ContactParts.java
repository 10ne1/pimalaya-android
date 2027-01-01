package org.pimalaya.contact;

import java.util.List;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.client.Clients;
import org.pimalaya.pimdir.PimdirDb;

/**
 * What the contact screens work over: store, contacts, books, pool, bridge.
 *
 * <p>The account list is the activity's live one, mutated on the main thread as
 * the pool reads it.
 */
public record ContactParts(
        PimdirDb pimdir,
        CardStore cards,
        PimdirContacts contacts,
        ContactPool pool,
        Clients clients,
        List<AccountEntry> accounts) {
    /** The account entry matching an email, or null. */
    AccountEntry accountFor(String email) {
        return AccountEntry.find(accounts, email);
    }

    /**
     * Stages the delete of a merged contact: every card behind it, each
     * against its own account.
     */
    void stageDelete(List<Entry> replicas) {
        for (Entry entry : replicas) {
            contacts.stageDelete(entry.book.url(), entry.id);
        }
    }
}
