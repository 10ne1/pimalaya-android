---
cairn: tasks
change: mail-threads
---

# Tasks

- [x] rust/src/mail/references.rs: the `References` ids of a header, asked for by every backend's listing
- [x] rust/src/offline/summary.rs: carried through the engine, stored as a role of their own
- [x] rust/src/search/conversation.rs: conversations joined on every id named; tests over missing messages
- [x] `MailThreads`, `MailStore`: rows by thread, a thread's tree; tests over the real index
- [x] `MailList`: a row per thread, its selection; `ThreadPage`; the reader's badge; the switch
- [x] A reply's `References` from its parent's
- [x] `MailStager`: a marker on every copy, one move to the trash
- [x] The emulator: a thread with a message missing, read, marked and deleted whole
- [x] CHANGELOG, spec, log, archive
