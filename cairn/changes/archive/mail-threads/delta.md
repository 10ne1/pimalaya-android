---
cairn: delta
change: mail-threads
---

## ADDED Requirements

### Requirement: The mail list groups by thread
Unless *Group by thread* is off in the app's settings, the mail list SHALL show one row per thread and account: where the newest of its listed messages is, under that message's sender and date, with the subject of the oldest listed and, for more than one, how many messages it has. The row SHALL be unread, starred or carrying an attachment when any of its listed messages is. One message in two shown mailboxes SHALL be one. A search, and a list with no search index or one still being built, SHALL show each message alone. The header SHALL go on counting messages.

#### Scenario: A mailing list's thread
- GIVEN an inbox holding a patch and two replies to it, the last one unread
- WHEN the list shows
- THEN it has one row for them, at the last reply's date, bold, under the patch's subject, counting 3

#### Scenario: The same thread in two accounts
- GIVEN two accounts both subscribed to a mailing list
- WHEN the list shows both
- THEN each account has its own row for the thread

### Requirement: A thread opens as a tree
A tap on a row of several messages SHALL open the thread's page: every message of that account's thread the phone holds, whatever mailbox it is in, each once, stepped in under the nearest message it names that is there, the replies to one by date. Messages in the trash or the junk SHALL be left out unless the thread was opened from there. The page SHALL open near its first unread message and say how many messages and unread ones it has; a row SHALL say its subject only where it is another than the one it answers. A tap SHALL open the message in the reader, or a draft in the composer, and leaving the reader SHALL lead back to the page. The reader of a message with others in its thread SHALL offer the thread, saying how many messages it has.

#### Scenario: A message that is not on the phone
- GIVEN a thread whose second message is older than the mail kept, and a third answering it
- WHEN the thread is opened
- THEN the third stands under the first

### Requirement: A thread is selected whole
Selecting a row of several messages SHALL select those it lists at that moment: marking, starring and deleting act on all of them, and none that arrives later. The selection and the question before a deletion SHALL count messages, one in two mailboxes once.

#### Scenario: Deleting a thread
- GIVEN a row of 14 messages, selected
- WHEN Delete is pressed
- THEN "Delete these 14 messages?" is asked, and a yes moves all 14 to the trash

### Requirement: Messages are threaded by the ids they name
The store SHALL keep the ids of a message's `References`, from its listing and from its body, as `summary_value` rows of the role `references`, the first id and the nearest 49 of a longer chain, beside its `In-Reply-To`. The search index SHALL join two messages naming one id, or one naming the other, whether or not that id's message is on the phone, and SHALL never join by subject. Of several `In-Reply-To` ids beside a `References`, none SHALL be read as the parent. Messages joined SHALL stay joined when another of them goes.

#### Scenario: A gap in a thread
- GIVEN a patch and an answer to a message that is not on the phone, its `References` naming both
- WHEN the index has taken them in
- THEN they are one thread

#### Scenario: Two patches of one subject
- GIVEN two messages of the same subject naming no common id
- WHEN the index has taken them in
- THEN they are two threads

## MODIFIED Requirements

### Requirement: The reader replies and forwards
The reader SHALL offer Reply and Forward in its bar (The reader leaves the page to the message). Reply SHALL answer everyone on it: the sender, and every other address in its `To` and `Cc`, each once and under its name, the account's own left out; a message the account sent itself answers its recipients. The reply SHALL be sent from the message's account, carry the subject behind one `Re:`, quote the text under a line naming who wrote it and when, and carry `In-Reply-To` and `References` built from the `Message-ID` and the `References` the store keeps for the message, its `In-Reply-To` standing in where it has none. Once queued, it SHALL mark the parent `\Answered` where the backend keeps that marker. Forward SHALL open on no recipient, the subject behind one `Fwd:`, and the message's headers over its text, with every file of the message (A forward takes the message's files). A reply SHALL take none.

#### Scenario: Replying to a message with a copy
- GIVEN a message from Ada to the account and Bob, copying Carol
- WHEN Reply is pressed
- THEN the composer goes to Ada and Bob, copies Carol, and the account's own address is on neither line

### Requirement: A message's markers can be written
The app SHALL write the `\Seen`, `\Answered` and `\Flagged` markers of one message in the store, and the next sync SHALL push the difference between the staged set and the set the source last agreed on, so a keyword the app does not model is never replaced. The markers are named the IMAP way whichever backend answers, JMAP's keywords mapping onto the same three (RFC 8621 section 4.1.1). On Graph `\Seen` is `isRead` and `\Flagged` the follow-up flag; Graph keeps no answered marker, so a Graph message never carries `\Answered` and writing one is refused. On Gmail `\Seen` is the absence of `UNREAD` and `\Flagged` is `STARRED`, with no answered marker either. On an account listed account-wide (JMAP, Gmail), where a message in several mailboxes is one, a marker SHALL go on each of its copies on the phone but All Mail's, which the sync sets.

#### Scenario: Marking a message read
- GIVEN a message the store holds without `\Seen`
- WHEN the reader marks it read
- THEN the stored placement carries `\Seen` and the list reflects it
- AND the next sync tells the server, over `UID STORE` or `Email/set`

#### Scenario: A keyword the app does not model
- GIVEN a message the server also marks `$junk`
- WHEN the reader flags it and the sync pushes
- THEN only `\Flagged` is added and `$junk` is left alone

#### Scenario: The server refuses
- GIVEN a server failing the write, for no rule the change breaks
- WHEN the sync pushes the marker
- THEN the failure is reported and the marker stays staged for the sync that follows

#### Scenario: The server refuses the change as it stands
- GIVEN a server refusing the write for a rule the change breaks (A mail push refused as it stands is held)
- WHEN the sync pushes the marker
- THEN the change is held and logged, and the mailbox's sync goes on

#### Scenario: A message in two mailboxes
- GIVEN a JMAP message listed in the inbox and in another mailbox, unread
- WHEN it is opened from the one
- THEN it is read in the other at once

### Requirement: A message is deleted into the account's trash
Deleting a message outside the trash SHALL stage a move into the mailbox the account records as its trash: the row SHALL leave its mailbox and show in the trash at once. The next sync SHALL relocate it as staged: on IMAP with MOVE, or where the server implements no MOVE with COPY and `\Deleted`, then `UID EXPUNGE` where it announces `UIDPLUS`; on Graph into the folder Graph names `deleteditems`, recognised by id when the roster is read; on Gmail with `messages.trash`; on JMAP through `mailboxIds`. On an account listed account-wide, deleting a message from a second mailbox while its move from the first waits SHALL take it out of the second alone, the move carrying it to the trash with its markers.

Deleting a message in the trash SHALL stage a removal, pushed as a permanent delete: on IMAP `\Deleted` then `UID EXPUNGE` (RFC 4315); on Graph `permanentDelete`; on Gmail `messages.delete`; on JMAP `Email/set` destroy. On an account listed account-wide (Gmail, JMAP), where one id names a message in every mailbox, a removal SHALL take the message out of its mailbox alone while the account holds the same server id live in another mailbox (Gmail's All Mail aside; a Message-ID, which two messages may share, tells nothing): a Gmail label removed, `messages.untrash` out of the trash, `messages.trash` out of `SENT` or `DRAFT` (which Gmail takes no label change of), a JMAP mailbox removed from `mailboxIds`; only a message held nowhere else SHALL be deleted for good. A mailbox that is a view of the account (JMAP's `all`, `flagged` and `important` roles, which list a message for what it is marked) holds no message; Gmail's stars and importance hold one outside the trash alone. On JMAP a message deleted, then deleted for good before any sync, SHALL be moved into the trash and destroyed there, a server being free to destroy nothing elsewhere; on an account listed account-wide (Gmail, JMAP), deleting it for good before that move went SHALL also stage its removal in every other mailbox holding it live, so it leaves the phone at once and is destroyed rather than only detached. Where an IMAP account records no trash, or the message sits in the trash of an account whose last session announced no `UIDPLUS` (an expunge without it is mailbox-wide), a delete SHALL stage `\Deleted` in place: the row stays, its line saying it is marked deleted, and the toast says so. An account no session recorded yet SHALL read as announcing it. A JMAP account recording none SHALL refuse the delete outright: RFC 8621 has no counterpart to `\Deleted`. Deleting a message still in the outbox SHALL cancel its submission and withdraw its staged sent copy, there being nothing on the server to tell.

On an account listed account-wide (Gmail, JMAP), where one id names a message in every mailbox, the trash row SHALL stay through the sync that relocates it, keeping its body, and SHALL be bound to the server's id by the trash's listing in that same sync when the trash is listed after the move; elsewhere it SHALL come back with the trash's next listing. Until it is bound, a delete for good, a restore or a read marker staged on it, while the move is being pushed too, SHALL wait for that listing, then reach the server against the id the listing binds it to: the create is recorded delivered (pimdir SYNC §2) before the relocation leaves, and what is staged on it is held rather than withdrawn. Once a pass ends, the app SHALL say which mailboxes hold a delete or a move waiting so for the server, each told once, a restart included; a create waiting with nothing staged on it SHALL tell nothing. A JMAP pass, like a Gmail one, SHALL read the account's changes again after it pushes a move, so the trash listed after it lands the message in that pass.

A move meeting a conflict, the message's or its binding's, SHALL be refused by the engine, staging nothing in either mailbox (pimdir SYNC §7): the delete or the move SHALL fail with the error dialog every refused write of a message shows, the message staying where it is.

Deleting SHALL ask first, from the reader and from a selection alike. The question SHALL name drafts when drafts alone are deleted, else messages. Where the delete removes messages for good, the question SHALL say how many, and that they go for good, from the server too.

#### Scenario: An account with a trash
- GIVEN an account recording a mailbox marked `\Trash`
- WHEN a message is deleted
- THEN the row leaves the list and shows in the trash at once

#### Scenario: A Gmail delete through the sync that pushes it
- GIVEN a Gmail account and a message deleted from the inbox
- WHEN a sync pushes the move and lists the trash after it
- THEN the trash row stays, bound to Gmail's id with its body, and never leaves the trash in between
- AND the next sync moves it there

#### Scenario: A Gmail trash row acted on before its listing
- GIVEN a Gmail message deleted from the inbox, the sync pushing the move not listing the trash
- WHEN it is deleted for good or restored from the trash, or was opened before the delete
- THEN the sync listing the trash deletes it, restores it or marks it read on Gmail, and it does not come back

#### Scenario: A Gmail delete the trash listed first
- GIVEN a Gmail message deleted from the inbox, the trash's listing naming it before the inbox pushed the move
- WHEN the inbox pushes its removal
- THEN the inbox label is removed and the message is never deleted for good

#### Scenario: Emptying a trash never opened
- GIVEN a selection of 12 messages in the trash, 9 of them never opened
- WHEN delete is pressed
- THEN the question says 12 of them go for good, from the server too

#### Scenario: Deleted twice before a sync
- GIVEN a JMAP message deleted from the inbox with no network, then deleted for good from the trash
- WHEN the network is back
- THEN the server is asked to move it to the trash, then to destroy it, and the inbox holds nothing waiting

#### Scenario: Deleted twice before a sync while held in another mailbox
- GIVEN a JMAP message in the inbox and in Work, deleted from the inbox with no network, then deleted for good from the trash
- WHEN the network is back
- THEN it leaves both mailboxes on the phone at once, the server moves it to the trash and destroys it, and the removal from Work settles quietly

#### Scenario: A message already in the trash
- GIVEN a message in the trash of a server announcing `UIDPLUS`
- WHEN it is deleted
- THEN the next sync expunges that one message, and no other

#### Scenario: An IMAP account with no trash
- GIVEN an account recording none
- WHEN a message is deleted
- THEN `\Deleted` is staged where it is, the reader is told so, and the row stays, marked deleted

#### Scenario: A JMAP account with no trash
- GIVEN a JMAP account recording none
- WHEN a message outside a trash is deleted
- THEN the delete is refused saying so, and nothing is staged

#### Scenario: A trash the filter leaves unticked
- GIVEN an IMAP account whose trash is unticked and was never listed
- WHEN a message is deleted from the inbox
- THEN it shows in the trash at once, and the next sync of the inbox moves it into the trash on the server, the trash still not listed by that mailbox's sync (MailMoveTest `aDeleteIntoATrashNeverListedIsStagedAndPushed`)

#### Scenario: A message deleted from two mailboxes at once
- GIVEN a JMAP message read on the phone, listed in two mailboxes, both copies selected
- WHEN they are deleted and the sync runs
- THEN the message is in the server's trash, read, and no change is refused

### Requirement: The index is the app's own shape over FTS4
The app SHALL keep a search index, index.db beside the store, in a shape of its own named `pimalaya-android` in `index_meta.shape` (pimdir SEARCH §2), at search-v1: the canonical index on SQLite 3.18, ordinary FTS4 tables in place of FTS5 over text io-pimdir folded, `unicode61` with `remove_diacritics=0` and prefixes of 2 and 3, a placement naming its body by `object.id`, and no `chunk`, `thread` or `split` table. It SHALL have two tables of its own, `mention`, the ids each message names, its parent last, and `conversation`, the conversation each id is in, both written at the end of each refresh run in the run's transaction, an id leaving once no message of its conversation is held. A snippet SHALL be cut from the body, and a thread's span SHALL be read from the store. The flag table SHALL hold keywords alone; `is:` and a `tag:` naming a system flag SHALL read `items.marks` as the store holds it. The app SHALL serve the canonical index statements its bridge binds and no others. It SHALL record in `index_meta.extraction` the revision of SEARCH §6 io-pimdir extracts under and in `index_meta.extractor` its own revision then io-pimdir's. It SHALL refuse and leave as it is an index of another shape or a later version, and rebuild one of its shape at an earlier version (versions ordered as SEARCH §2 says: drafts by number, every draft below every release, releases by major; one of no form the order reads refused), under another tokenizer or schema, recording another extraction or extractor, or built from another store. The index SHALL be refreshed by io-pimdir's refresh at start, after each engine write batch and at the end of each sync, a run of at most 200 rows of the store's feed per transaction, each run a deferred transaction that takes no lock of the store.

#### Scenario: A sync writing while the index refreshes
- GIVEN a refresh run reading the store
- WHEN a sync writes a page to the store
- THEN the write goes through, the run holding no lock on the store

#### Scenario: A fresh install
- GIVEN no store on the device
- WHEN the app first starts and the index refreshes
- THEN the store is created before the index reads it, and index.db holds its `index_meta` after that first start

#### Scenario: An index another program built
- GIVEN an index.db whose `index_meta.shape` is `canonical`
- WHEN the app opens its index
- THEN it neither reads, writes nor deletes it, and the mail search answers from the sender and subject alone

#### Scenario: An index extracted by an earlier build
- GIVEN an index of this shape whose `index_meta.extractor` names another revision
- WHEN the app opens its index
- THEN the index is rebuilt, every body extracted again

## REMOVED Requirements

None.
