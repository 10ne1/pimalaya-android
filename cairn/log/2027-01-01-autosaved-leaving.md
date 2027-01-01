---
cairn: log
change: autosaved-leaving
date: 2027-01-01
---

# Leaving an autosaved message asks nothing

The composer asked whether to save a message the drafts already held, only because an autosave had put it there.

- `MessageCompose.settle` leaves at once when an autosave holds what the fields say, the draft kept and uploaded.
- With more typed since, it asks as before, and says that a no takes the draft back to before it was autosaved.

Capabilities moved: mail.
