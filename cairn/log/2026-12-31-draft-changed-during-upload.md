---
cairn: log
change: draft-changed-during-upload
date: 2026-12-31
---

# A draft changed while its upload is under way goes from the server too

`fileDraft` runs without the store lock, so a draft saved again, sent or discarded while its upload was in flight could be withdrawn before `DeliverPlacement` ran, leaving the copy the server had just accepted stranded in Drafts to return on the next listing.

- In `MailEngine.pushAdd`, after `fileDraft` returns, a single block under `locks.store` settles the draft: if it is still a live pending create or already a staged removal in the drafts collection (discarded to the trash meanwhile), its provisional binding is marked delivered at once (`offline.deliver`); if another listing already landed it under a server handle, it is left alone; if it was withdrawn outright (saved again, sent or deleted), it is written back in one `offline.applyWrites` transaction as a delivered tombstone so no list shows it meanwhile and the next listing lands it by `Message-ID` and removes it from the server.
- Failed or refused imports still exit before settling, so they retry or hold as before.
- `PimdirStorage.pending` sees the delivered tombstone as a bound deleted item, so `SyncPasses.owing` and `MailUpload` take the drafts mailbox on the next upload without waiting for a manual sync.

Capability moved: mail.
