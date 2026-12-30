---
cairn: log
change: unsent-message-kept
date: 2026-12-30
---

# The message being written is kept on the phone

A crash, an empty battery or a rotation lost whatever the composer held.

- `KeptMessage` keeps it in `unsent-message.json` beside the store, every three seconds when it changed and as the app leaves the screen: flushed, then renamed over the version before. A file rather than an item of the store, since a composed message has lost what the composer holds (the Markdown, a half typed address).
- A screen made anew opens the message again, any other start offers it. The composer asks about an unsent message before it opens on another.
- Queued, discarded, or its account removed, it is forgotten.

It is no draft: no mailbox holds it, and leaving the composer still asks to discard.

Capabilities moved: mail.
