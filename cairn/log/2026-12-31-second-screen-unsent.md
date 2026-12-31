---
cairn: log
change: second-screen-unsent
date: 2026-12-31
---

# A second screen leaves the message being written alone

A second screen opening in the same process while the composer held a message on the first screen called `recoverUnsent()`, moving `unsent-message.json` into Drafts and deleting the file under the live composer, and destroying the second screen nulled the process-wide `onBackgroundEnd`, `onUploadEnd` and `onFolded` callbacks.

- `AppState.writers` records the live `MainActivity` instances whose composer is open, updated from `MessageCompose.onWriting` when writing starts or stops and removed in `onDestroy()`. `onPostCreate()` calls `recoverUnsent()` only when `writers` is empty, so a second live screen leaves the file alone while a swiped-away screen or a crashed process still recovers it on the next start.
- `AppState.onBackgroundEnd`, `AppState.onUploadEnd` and `PimdirIndexDb.onFolded` are now thread-safe `CopyOnWriteArraySet<Runnable>` listener sets that each screen adds its own callbacks to in `onCreate()` and removes in `onDestroy()`, invoked from worker threads without one screen dropping another's callbacks.

Capability moved: mail.
