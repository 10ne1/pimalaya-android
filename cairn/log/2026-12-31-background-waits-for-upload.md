---
cairn: log
change: background-waits-for-upload
date: 2026-12-31
---

# Background check waits when an upload holds the sync lock

`BackgroundJob.run` used non-blocking `Locks.takeSync()` and returned immediately whenever an upload held the sync lock, pushing the background check out to the next 15-minute period.

- When the sync lock is held by an upload (`AppState.uploading`), `BackgroundJob.run` now waits for it with `Locks.takeSync(PATIENCE)` (2 minutes, matching `UploadJob.PATIENCE`). When anything else holds the lock, it still gives up at once.
- `onStopJob` interrupts the lock wait immediately (under a private lock so no thread is ever interrupted once the sync begins), clearing the interrupt status before returning.
- Once the lock is acquired, `run` re-checks `stopped`, `state.onScreen` and `storeRefused()` and releases the lock immediately without running the check if any of them changed while waiting.

Capabilities moved: mail, offline-store.
