---
cairn: log
change: composer-state
date: 2026-12-31
---

# The composer tells whether the message is saved

A draft opened again was titled *New message*, and nothing told whether what was typed had been saved but trying to leave.

- `MessageCompose.showState` titles the bar *Draft* over a message the drafts hold, says under it *Not saved* or when it was saved, and leaves the save button inert with nothing new to save. A change in any field asks for it, once in 300 ms, reading the text as Markdown being the costly part.
- `Prefill.savedAt` is when the draft was saved: now for a save, the message's date for one opened.
- `page_bar_lead` has a line under its title, gone from every page but the composer.
- The save button no longer answers over a blank or an unchanged message, so the notices it gave there are gone.

Capabilities moved: mail.
