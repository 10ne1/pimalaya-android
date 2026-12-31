---
cairn: log
change: deleted-more-progress
date: 2026-12-31
---

# Deleted items shows progress only when Load more starts

`DeletedItemsPage.more` turned `deleted_progress` visible and grew `shown` before calling `SyncCoordinator.loadMore`, so any early return from `loadMore` (mail not allowed on the network, a sync already running, the background fill listing, or `startSync` refused) left the spinner showing with nothing running to clear it.

- `MailSync.loadMore` and `SyncCoordinator.loadMore` now return `boolean`: `true` when the step started or was held in `afterUpload` to run once an upload ends, and `false` on every other early return.
- `DeletedItemsPage.more` now checks that return before showing `deleted_progress` and growing `shown`. When held behind an upload, the bar stays visible and `shown` grows so the deferred step displays its new rows once it finishes, and `MainActivity.uploadEnded` refreshes the page even if the deferred step later declines to run.
- `MailList`'s footer tap keeps its existing behaviour unchanged.

Capability moved: offline-store.
