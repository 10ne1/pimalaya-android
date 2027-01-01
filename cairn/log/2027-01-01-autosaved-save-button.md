---
cairn: log
change: autosaved-save-button
date: 2027-01-01
---

# The save button is inert over an autosaved message

It went on answering after an autosave, with nothing new to store.

- `MessageCompose.savable` counts an autosave holding the same text as a save, so the button answers from the next change on, until that is saved too.
- Leaving the composer asks as before. Save pressed while an autosave runs still makes the draft its writer's.

Capabilities moved: mail.
