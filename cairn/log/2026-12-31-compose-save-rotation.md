---
cairn: log
change: compose-save-rotation
date: 2026-12-31
---

# Hand an in-flight draft save to the recreated composer screen

`MessageCompose.save` ran `drafts.save` on the activity's `host.interactive` executor and wrote the new draft id to `unsent-message.json` only after it returned. Rotating the phone mid-save destroyed the old screen (shutting down `host.interactive` and dropping its callback) while the new screen read the old draft id from `unsent-message.json`, so its next save removed nothing and left two drafts.

- `MessageCompose.save` now runs on a process-wide single-thread executor (`SAVES`) and records an `InFlight` handle naming the target screen and continuation, still writing the new draft id to `unsent-message.json` only after `drafts.save` succeeds.
- `MessageCompose.resumeUnsent` snapshots any in-flight save before reading `unsent-message.json`, opens the composer immediately without blocking the main thread, and rebinds the in-flight save to the new screen (`busy(true)` until done). One `finishSave` path applies the outcome on whichever screen is live, setting the saved version as the untouched baseline on success (keeping anything typed on the new screen) or reporting the error with the old draft id on failure.

Capability moved: mail.
