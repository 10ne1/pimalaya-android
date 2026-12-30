---
cairn: log
change: draft-rows
date: 2026-12-30
---

# A draft's row names whom it is written to

A draft was listed under its sender, the reader's own address, so nothing but the mailbox on the third line told it from any other message, nor one draft from another.

- `MailStore` reads a draft's recipients beside its row (io-pimdir's `LOAD_VALUES`), a draft being any message the account's drafts mailbox holds, read once a page. JMAP's all mail lists a draft too, and the listing carries no draft marker.
- `MailList` writes *Draft* in the accent's ink, then the recipients or that there are none yet, and gives the row the first recipient's avatar, or the drafts' glyph.
- `MailDrafts` summarises a saved draft from its body, where it stated the first To address alone.

Capabilities moved: mail.
