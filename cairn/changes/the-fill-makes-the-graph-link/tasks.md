---
cairn: tasks
change: the-fill-makes-the-graph-link
---

# Tasks

- [x] The fill's queue takes a Graph mailbox holding no link once no chunk is left (mail/MailFill.java, MailStore.checkpointed)
- [x] The step runs the round a pass would (MailEngine.fill)
- [x] A mailbox's pass and the fill's round exclude each other (MailEngine.sync)
- [x] Tests, seen failing first: the pass after a fill asks for a delta from the link; no link step on another backend, off Wi-Fi, or again after a failure; a pass meeting the round under way waits, then asks for the changes
- [x] CHANGELOG
- [ ] Device check by the owner: add a Microsoft account, leave the app open on Wi-Fi until the dock goes and a minute more (the links are made after the older mail, with no dock of their own), then pull: the pass is as short as the second one
- [x] Fold into spec/mail.md (2027-01-01)
- [ ] Log, once the device check is done
