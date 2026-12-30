---
cairn: log
change: uploads-by-itself
date: 2026-12-30
---

# What was written goes out by itself

A draft saved or a message sent stayed on the phone until a pull or the background interval, so a message begun on the phone could not be gone on with elsewhere.

- `MailUpload` asks Android for a job once a message is queued, or once the composer or the app is left with a draft changed. The job needs a network, any, and outlives the app and a restart; the app asks again each time it is opened, a stop by force dropping the job. It names no delay: a job due after one ran up to two minutes late in the emulator.
- `UploadJob` runs it under the sync lock, with the app on screen too, showing nothing; it waits for a sync under way, and comes back when the upload failed. A pull asked meanwhile runs after it.
- `SyncPasses.mailPass` without a listing, on a metered network or for an upload, also syncs the drafts and the sent mail where they hold something the server takes. An upload takes them unticked too: the filter ticks the inbox alone to begin with.

Capabilities moved: mail.
