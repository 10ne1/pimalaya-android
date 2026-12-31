---
cairn: log
change: upload-notifies-new-mail
date: 2026-12-31
---

# Notify new inbox mail brought in by an upload

When an upload lists an account's Inbox (after a restore to the Inbox or when a message deleted for good was listed there), any new unread mail that listing landed was already in the store by the time the next background check ran, so it was never notified even with notifications on for the account.

- Extracted `BackgroundCheck.mailPass(Context, SyncPasses, SyncScope, boolean, BiConsumer)` so both `BackgroundCheck.run` and `MailUpload.run` share the same arrival detection (`unreadInbox` before and after, inbox coverage floor, `BackgroundCheck.notifies`, and `arrivedBodies` when `MailNetwork.allowed`).
- `UploadJob.run` passes a callback to `MailUpload.run` that calls `BackgroundJob.notify` when `!app.state.onScreen` (checked both before the pass and before posting). Because `UploadJob` holds the sync lock across the pass and notification, a background check running later or waiting on the lock sees the arrived messages in its pre-pass snapshot and does not notify them a second time. A message restored to the Inbox is already staged there before the pass, so it is in the pre-pass snapshot and never notifies; drafts and sent copies are not in the Inbox.
- Added `MailClient.open(Account)` and routed `SyncPasses.signIn` through `clients.mail().open(...)` so `SyncPasses` mail passes use the injected `MailClient`.

Capability moved: mail.
