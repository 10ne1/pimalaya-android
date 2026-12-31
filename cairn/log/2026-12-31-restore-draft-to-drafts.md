---
cairn: log
change: restore-draft-to-drafts
date: 2026-12-31
---

# A discarded draft restores to Drafts

`MailStore.restoresTo` sent every message written by the account's own address to Sent, so a discarded draft restored from Deleted items went to Sent on IMAP and vanished until Drafts was listed on JMAP (or stayed in Sent on the phone, never filed, when discarded before its upload).

- `MailStore.restoresTo` now checks `Flags.Marker.DRAFT` after an unpushed move's source and before the sent-mail check, returning the account's drafts mailbox when it has one.
- `jmap::named` now maps JMAP's `$draft` keyword to `\Draft` for both rounds and deltas (`project`), so trashed JMAP drafts carry the marker too.

Capability moved: mail.
