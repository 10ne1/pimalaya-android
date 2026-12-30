---
cairn: log
change: drafts-in-the-mailbox
date: 2026-12-30
---

# Drafts are saved in the mailbox

The message kept on the phone was no draft: no mailbox listed it, and a new message could not be begun before it was dealt with.

- The composer's bar saves a draft and throws one away; leaving asks whether to save (yes, no, cancel). New messages are always blank.
- `MailDrafts` stages a draft into the drafts mailbox, a save over an earlier version staging its removal after it, and reads one back through `rust/src/mail/draft.rs`. A draft the composer would lose part of opens in the reader.
- `MailEngine` files a draft where `BackendInfo.filesDrafts`: `APPEND` on IMAP, `Email/import` on JMAP, creates before removals. On Graph and Gmail it stays on the phone.
- `KeptMessage` holds the open message alone: after a crash it goes to the drafts, nothing asked.

Capabilities moved: mail.
