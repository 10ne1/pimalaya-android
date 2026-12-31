---
cairn: log
change: mail-collection-lock
date: 2026-12-31
---

# Mail runs serialize per mailbox under the collection lock

The background fill (`SyncCoordinator.listMail` -> `MailEngine.widen`) lists mailboxes without taking `locks.sync`, so an upload (`UploadJob`) or Deleted items' "Show more" (`loadMore` -> `widen`) could run `syncImmutable` on the same mailbox at the same time on one round state, risking duplicate pushes or clobbered checkpoints.

- `MailEngine.sync`, `widen`, `syncSince`, `reach`, and `land` now acquire `locks.collection(PimdirSummary.MAIL, collection)` before reading coverage and release it in `finally`, matching `ContactEngine` and `CalendarEngine`.
- Reentrant locking allows `widen` and `syncSince` to call `sync` on the same mailbox; different mailboxes take distinct locks and still run side by side.
- Lock order stays `locks.sync` -> `locks.collection` -> `locks.store`, never nested across two collections and never called on the main thread. `MailEngine.download` does not touch round or checkpoint state and stays outside the collection lock.

Capability moved: mail.
