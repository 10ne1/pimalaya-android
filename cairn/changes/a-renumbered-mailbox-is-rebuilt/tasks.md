---
cairn: tasks
change: a-renumbered-mailbox-is-rebuilt
---

# Tasks

- [x] The UIDVALIDITY of the mailbox open kept beside its name, and compared by every command naming a UID (rust/src/mail/imap.rs, rust/src/mail/imap/relocate.rs)
- [x] The checkpoint a UID was listed under carried by each write and each round (client/MessageRef.java, client/MailRequest.java, PimdirStorage.checkpointOf)
- [x] A listing of a renumbered mailbox says so, listing nothing (rust/src/mail/listing.rs, `MailPage::renumbered`)
- [x] The offline driver rebuilds the collection, then syncs it again, a parked rebuild reported as a parked round (rust/src/offline.rs)
- [x] A rebuild leaves out what lies below the mailbox's floor and the store does not hold (MailEngine.rebuilt)
- [x] A copy waits when its mailbox was rebuilt by another session since the sync loaded it (PimdirStorage.originates)
- [x] Tests, seen failing first: each write refused, with MOVE and without, a mailbox open already included, the two listings, the rebuild before the sync (rust/src/mail/wire.rs, rust/src/mail/imap/relocate.rs, rust/src/offline.rs); staged actions across a renumbering, a refused write waiting, a copy out of a renumbered mailbox, the floor of a rebuild (MailRenumberTest)
- [x] CHANGELOG
- [ ] A body download compares too
- [ ] Review by the owner, then fold into spec/mail.md and spec/offline-store.md, log
