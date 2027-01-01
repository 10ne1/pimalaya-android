---
cairn: log
change: recipient-quoted-at
date: 2027-01-01
---

# A recipient with a quote and two @ is refused

`"a"@b@example.com` passed for an address with a quoted local part, as it starts with a quote. Only one quoted from end to end may hold an `@`.

Capabilities moved: mail.
