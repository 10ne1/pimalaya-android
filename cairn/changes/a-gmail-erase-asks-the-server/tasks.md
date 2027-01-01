---
cairn: tasks
change: a-gmail-erase-asks-the-server
---

# Tasks

- [x] The user's erase remembered per message, forgotten once pushed, on a move out of the trash and with the account (mail/MailPolicy.java, MailStager.java, MailStore.java)
- [x] A Gmail removal naming no destination deletes only the user's erase (MailEngine.erases); `live_elsewhere` left to JMAP, its All Mail exception gone
- [x] The labels read right before the delete, the message kept once it left the mailbox (rust/src/mail/gmail.rs, `destroy_message`)
- [x] Tests, seen failing first: an erase beside a stale row, one staged before the trash lands the message, a restore put back in the trash elsewhere (MailMoveTest); the requests an erase makes while trashed, restored and gone (rust/src/mail/gmail/tests.rs)
- [x] CHANGELOG
- [ ] `aDeleteMovesIntoTheTrashThenErases[google-gmail]` green, run by the owner, then the matching line of e2e-suite ticked
- [ ] Fold into spec/mail.md, log
