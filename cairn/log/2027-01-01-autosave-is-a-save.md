---
cairn: log
change: autosave-is-a-save
date: 2027-01-01
---

# An autosave counts as a save

With more typed since an autosave, a no on leaving took the draft back to before it, so text already in the drafts could go. It now lets go only what was typed since the last save, autosave or not.

- `MessageCompose` opens on what an autosave stored as on a save by hand, `Prefill.autosaved` being for the bar's words alone. The version from before, kept to be put back, and `MailDrafts.revert` are gone.
- No autosave runs under the composer's question, whose answer may be to let the text go. The app left under it, the question goes and the message is autosaved.
- A start after a crash never saves an autosaved, unchanged message again, its draft sent or deleted elsewhere since included.

Capabilities moved: mail.
