---
cairn: log
change: envelope-refuses-unparsed-recipient
date: 2026-12-31
---

# Envelope refuses any recipient with no parsed address

`compose::envelope` filtered `MimeAddressList::mailboxes()` to `mailbox.address`, so a message addressed to both valid and unparsed recipients (such as `ann@example.com, jösé@example.com` or `ann@example.com, "Doe`) silently dropped the unparsed recipient and went out to the others alone.

- `compose::envelope_addresses` now returns `Result<Vec<String>, BridgeError>` and refuses any mailbox in `To`, `Cc` or `Bcc` with no parsed address, naming its decoded `name` (`\`<name>\` is not an email address`, matching `smtp.rs`).
- Because `Outbox.queueSubmission` calls `store::submit_payload` -> `compose::envelope` before enqueuing or staging a sent copy, the refusal reaches `MessageCompose.send`'s error dialog with nothing queued, nothing in Sent, and the composer still open on the message; saving as a draft (`compose` with `unfinished = true`) still works.
- Closed groups (`team: a@example.com;`), display names and `"The message has no recipient"` behave as before. Messages already queued on `PimdirQueue` (and retries via `resendOutgoing`) use their stored `submit` payload via `compose::stated` without re-running `compose::envelope`.

Capability moved: mail.
