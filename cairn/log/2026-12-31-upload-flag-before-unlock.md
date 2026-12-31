---
cairn: log
change: upload-flag-before-unlock
date: 2026-12-31
---

# Clear the uploading flag before releasing the sync lock

In `UploadJob.run`, `locks.releaseSync()` ran before `app.state.uploading = false`. A second upload waiting on `takeSync(PATIENCE)` could take the lock and set `app.state.uploading = true` before the first cleared it back to `false`, causing a pull-to-refresh asked meanwhile (or re-run from `onUploadEnd`) to see `uploading == false` and be dropped instead of held until the second upload ended.

- `UploadJob.run` now sets `app.state.uploading = true` right after taking the sync lock and clears `app.state.uploading = false` (and updates `backgroundRan`) before `releaseSync()`, matching `BackgroundJob`'s ordering for `backgroundRunning`.
- When the first upload's `onUploadEnd` invokes `SyncCoordinator.uploadEnded()` -> `startSync` while a second upload already holds the lock, `screens.uploading()` stays `true`, so `startSync` holds the pull back in `afterUpload` until the second upload ends.

Capability moved: mail.
