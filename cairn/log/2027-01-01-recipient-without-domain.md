---
cairn: log
change: recipient-without-domain
date: 2027-01-01
---

# A recipient with no domain is refused before the queue

A word typed alone in an address field, `bob`, parses as an address, so the message was queued and refused only by the server, if at all. `envelope` now refuses an address with no `@`, naming it, as it does one that does not parse: nothing is queued and the composer stays open.

Capabilities moved: mail.
