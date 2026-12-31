---
cairn: log
change: jmap-discarded-draft-upload
date: 2026-12-31
---

# File JMAP drafts discarded before upload through Drafts into Trash

On JMAP, a draft discarded before its first upload becomes a pending create in Trash, which `MailEngine.pushAdd` skipped because JMAP only accepts `Email/import` into Drafts or Sent. The draft stayed on the phone alone.

- `MailEngine.pushAdd` now detects an unpushed draft create in Trash on backends that file drafts without `APPEND` (JMAP), files it into Drafts via `fileDraft`, settles a delivered tombstone in Drafts via `settleDraft`, and leaves Trash's pending create undelivered (now linked to Drafts's delivered tombstone as its move source). If the draft was restored or erased during or after the import, `settleDraft` and `takeBack`/`stageErase` leave one draft in Drafts or destroy it on the server with nothing left behind.
- `SyncPasses.owing` includes Trash (before Drafts) when it holds an unpushed, unrefused draft create with no move source (`MailEngine.hasTrashedDraft`, checking `PimdirStorage.refusedHandles` so refusals do not retry forever). `SyncPasses.upload` follows up on Drafts when an unrefused removal stands there, moving the newly imported draft to Trash and then listing Trash via `awaited` in the same upload, or finishing the move on the next upload/sync after a cut without re-importing.
- IMAP continues to `APPEND` directly to Trash; Gmail and Graph (`filesDrafts == false`) are unchanged.

Capability moved: mail.
