---
cairn: log
change: draft-autosave
date: 2027-01-01
---

# A message being written is autosaved to the drafts

What was typed was kept on the phone alone until its writer saved it, so nothing of it could be gone on with elsewhere, and only a crash moved it to the drafts.

- `MessageCompose.autosave` saves it 30 seconds after the last change, and from `MainActivity.onStop` unless the screen is only made anew. The notice of one made on leaving waits for the app to be back, Android showing none before.
- Leaving the composer asks as before, whatever was autosaved. `MailDrafts.autosave` keeps the source of the draft it replaces in the message, and in the file of the message being written, and `MailDrafts.revert` puts it back under a new `Message-ID`.
- Yes, the save button and a start after a crash add no version when the autosaved one holds the same text.
- The bar says *Auto-saved* and when.
- The message a crash left is moved to the drafts after any save under way, so an autosave made by a screen just closed is not saved twice.

Capabilities moved: mail.
