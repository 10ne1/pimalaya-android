---
cairn: log
change: recipient-missing-a-side
date: 2027-01-01
---

# An address missing a side is refused before the queue

Only the `@` was asked for, so `bob@` and `@example.com` were queued, said to be sending, and refused by the server. `envelope` now asks for something on both sides of the last `@`, naming the recipient it refuses.

Capabilities moved: mail.
