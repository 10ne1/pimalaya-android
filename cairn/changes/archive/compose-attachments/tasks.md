---
cairn: tasks
change: compose-attachments
---

# Tasks

- [x] rust/src/mail/part.rs: one file as a part, a part made 7-bit; tests
- [x] rust/src/mail/compose.rs: `multipart/mixed`; rust/src/mail/draft.rs: parts read back; tests
- [x] rust/src/ffi/mail.rs: compose into a file, reopen from a file into a directory, encode a file, read a part's content
- [x] rust/src/offline/wire.rs: an add whose body is filed (`persisted`)
- [x] `MailDrafts`, `MailSubmit`: composed and filed from disk
- [x] `ComposeFiles`: the directories, the copy, the sweep
- [x] `MessageCompose`, `KeptMessage`: the list, the rows, the picker, the waits
- [x] `MainActivity`: the picker's result; strings in values/ and values-fr/
- [x] Unit tests; the emulator: another client's draft, a real send, 25 MB, the app stopped under the picker
- [x] CHANGELOG, spec, log, archive
