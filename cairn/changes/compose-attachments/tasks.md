---
cairn: tasks
change: compose-attachments
---

# Tasks

- [ ] rust/src/mail/part.rs: one file as a part, a part made 7-bit; tests
- [ ] rust/src/mail/compose.rs: `multipart/mixed`; rust/src/mail/draft.rs: parts read back; tests
- [ ] rust/src/ffi/mail.rs: compose into a file, reopen from a file into a directory, encode a file, read a part's content
- [ ] rust/src/offline/wire.rs: an add whose body is filed (`persisted`)
- [ ] `MailDrafts`, `MailSubmit`: composed and filed from disk
- [ ] `ComposeFiles`: the directories, the copy, the sweep
- [ ] `MessageCompose`, `KeptMessage`: the list, the rows, the picker, the waits
- [ ] `MainActivity`: the picker's result; strings in values/ and values-fr/
- [ ] Unit tests; the emulator: another client's draft, a real send, 25 MB, the app stopped under the picker
- [ ] CHANGELOG, spec, log, archive
