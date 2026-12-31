---
cairn: log
change: compose-delete-busy
date: 2026-12-31
---

# Composer holds its actions while discarding a draft

`MessageCompose.deleteDraft` did not set `busy(true)` while `MessageView.stageDelete` ran on `host.io`, so Save, Send, Discard and Close remained active and could save another version, queue the message or leave the composer while the delete was in flight.

- Added a package-private `MessageView.stageDelete(List<StoredMessage>, Consumer<Boolean>)` overload that always invokes its callback on the main thread with whether the delete succeeded (`false` when refused for lack of a trash or when the write fails); the existing `Runnable` overload delegates to it and keeps all other callers unchanged.
- `MessageCompose.deleteDraft` now calls `busy(true)` before `stageDelete`, clears `busy(false)` on every outcome, and leaves the composer only when the delete succeeded, keeping the composer open and usable on refusal or failure.

Capability moved: mail.
