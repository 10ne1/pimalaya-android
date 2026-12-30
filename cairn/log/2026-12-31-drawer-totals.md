---
cairn: log
change: drawer-totals
date: 2026-12-31
---

# The drawer counts unread messages or all of them

A mailbox kept for reference is told by how much it holds, not by its unread mail, and the phone, which lists mail down to a floor, cannot count that itself.

- *Counts in the menu*, in the account's settings, is now a line per mailbox with *None*, *Unread* and *All*. The drafts, which always counted every message, start on *All*.
- The bridge's `Mailbox` carries `total`, `Mailbox/get`'s `totalEmails`, which every pass already read and dropped; null from IMAP, Gmail and Graph, whose rosters state none without a further request.
- A mailbox listed whole is counted on the phone, so what is written or removed there counts at once; any other shows the server's last total, never under what is held.
- A pass that found something to send reads the roster again at its end, as the first reading was before its own writes.
- The unread count is drawn darker than a total.

Capability moved: mail.
