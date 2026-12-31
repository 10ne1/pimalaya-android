---
cairn: log
change: gmail-trash-steps
date: 2026-12-31
---

# Deleted items uses the same alone-step rule as the mail list for Gmail trash

`MailStore.trashSteps` checked coverage (`!edge.listed || edge.limit != null`) while `MailList` asked `MailWindow.moreAlone` for Gmail. Because a Gmail trash carries no coverage floor once listed, "Show more" disappeared from Deleted items while Gmail's trash still had older mail.

- Moved the alone-step check to `MailStore.moreAlone(Edge)` and called it from both `MailStore.trashSteps` and `MailList.footerOf`: Gmail trashes step while `MailWindow.moreAlone` holds (moving the trash's own frontier until `exhausted` marks it whole); JMAP, IMAP and Graph trashes still follow coverage (`!edge.listed || edge.limit != null`).

Capabilities moved: mail, offline-store.
