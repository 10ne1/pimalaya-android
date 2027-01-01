---
cairn: delta
change: a-renumbered-mailbox-is-rebuilt
---

# Delta: mail, offline-store

## ADDED Requirements

### Requirement: An IMAP write compares the UIDVALIDITY of its UID
(mail) A command naming a message by UID to write it (a marker, a move, a copy, a delete, an expunge, and the header read before a copy) SHALL compare the UIDVALIDITY its mailbox's SELECT or EXAMINE stated with the one the UID was listed under, a mailbox open already included, and SHALL be refused when both are known and differ, nothing changed on the server. A copy SHALL compare the one of the mailbox it copies from. The refusal SHALL be none for good (A mail push refused as it stands is held): the change SHALL stay staged and the mailbox's pass SHALL fail, saying the next sync lists it again. A copy whose mailbox was rebuilt by another session since the sync loaded it SHALL wait for the next sync.

#### Scenario: Renumbered between the listing and the write
- GIVEN a message deleted on the phone, and a sync listing its IMAP mailbox
- WHEN the server renumbers the mailbox before the sync deletes the message
- THEN nothing is deleted, the delete stays staged, and the next sync deletes that message and no other

### Requirement: A renumbered IMAP mailbox is rebuilt
(mail) A listing of an IMAP mailbox whose UIDVALIDITY is not the one the store holds it under SHALL say so and list nothing, a delta and a round alike. The bridge SHALL then rebuild the collection (pimdir SYNC §8), each message found again by its identity and carried onto its new UID with its body, its markers and what is staged on it, and sync it again in the same pass. A rebuild lists the mailbox whole: a message dated below the mailbox's floor SHALL be left out unless the store holds it. One finding most of the messages gone SHALL park as a round does, nothing written.

#### Scenario: Actions staged before a renumbering
- GIVEN an IMAP message deleted on the phone and another marked read, not synced yet
- WHEN the server renumbers the mailbox, then the phone syncs
- THEN those two messages are deleted and marked read under their new UIDs, and every other keeps its subject, its body and its markers

#### Scenario: A mailbox keeping six months
- GIVEN an IMAP mailbox of ten years of mail, the phone keeping six months of it
- WHEN the server renumbers it and the phone syncs
- THEN the phone holds the same messages as before

## MODIFIED Requirements

### Requirement: A pass asks what changed
(offline-store) After the sentence on a cursor the server rejects, add: A collection whose remote gave its members other handles SHALL be rebuilt instead (A renumbered IMAP mailbox is rebuilt), never enumerated as if the handles held still named the same members.

## REMOVED Requirements
