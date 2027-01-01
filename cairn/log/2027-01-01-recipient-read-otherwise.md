---
cairn: log
change: recipient-read-otherwise
date: 2027-01-01
---

# A message goes to the addresses its chips show, or not at all

An address is free text until it is a header, and a header may read it otherwise: `<ann lee@example.com>` sent to `lee@example.com`, and `ann@example.com:`, the start of a group, sent to nobody while the others got the message. Composing a message to send reads each recipient back from its own header text and refuses, by name, one that does not come back as the one address it was. A draft is still saved as typed.

Capabilities moved: mail.
