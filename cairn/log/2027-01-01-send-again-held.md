---
cairn: log
change: send-again-held
date: 2027-01-01
---

# A message sent again goes as the one the server kept

A message that may have gone keeps its draft on the server. *Send again* imported it anew, which a server that takes a Message-ID once answers with `alreadyExists`: it never went, nor did one whose draft a failed send could not destroy. It now goes as the message that is there, and is filed in Sent, out of the Trash as well.

Capabilities moved: mail.
