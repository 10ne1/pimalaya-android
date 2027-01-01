---
cairn: change
id: a-renumbered-mailbox-is-rebuilt
status: active
created: 2027-01-01
---

# A renumbered IMAP mailbox is rebuilt before it is written

## Why

An IMAP server may number a mailbox anew, its UIDVALIDITY changing (RFC 3501 2.3.1.1): a mailbox deleted and made again, a server migrated or restored. Each UID then names another message. The audit of 2026-12-25 (C5) found that a write compares nothing: a mailbox renumbered between a pass's listing and its writes has another message flagged, moved, copied or deleted.

Refusing the write is not enough. A delta whose UIDVALIDITY moved is answered by a whole round of the new UIDs, and the engine takes each one for the message it already holds under that number: the action staged on message 1 is pushed by the same pass to the message numbered 1 now, and the rows take each other's subjects. Tried on the real engine and store, erasing one message and marking another read before a renumbering deleted a third one and marked the first.

pimdir has the answer (SYNC §8): the collection is rebuilt, each message found again by its identity and carried onto its new UID with its body and what is staged on it. The store reads it already, and nothing ever asked for it. Neverest does both since 2026-12-26.

## What

- **A write naming a UID compares.** Marker, move, copy, delete, expunge, and the header a copy reads first: each carries the checkpoint its UID was listed under, and is refused, nothing written, when the mailbox's own SELECT or EXAMINE states another UIDVALIDITY. "IMAP mailbox INBOX was renumbered since it was listed, the next sync lists it again". It is no refusal for good: the change stays staged. A copy carries the checkpoint of the mailbox it copies from.
- **A listing says the mailbox was renumbered** rather than listing it, a delta and a round alike, when its UIDVALIDITY is not the one the store holds the mailbox under.
- **The mailbox is rebuilt, then synced**, in the same pass (`pimdir_rekey`): staged actions reach their message by its new UID.
- **A rebuild keeps the mailbox's floor.** It lists the mailbox whole, and what is dated below the floor is left out unless the store holds it.
- **A rebuild finding most messages gone parks**, as a round does, and the user is asked the same question.

## Out of scope

- A body downloaded by UID between the renumbering and the next listing is not compared yet, where Neverest compares it.
- The cost of a rebuild: the header fields of the whole mailbox read again, 500 to a page, and one write. It happens once per renumbering.
- A server stating no UIDVALIDITY: nothing to compare, written as before.
