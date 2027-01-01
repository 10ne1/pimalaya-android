---
cairn: log
change: sent-copy-waits
date: 2027-01-01
---

# The copy of a message not sent owes no upload

On an IMAP account, the copy staged in the sent mailbox counted as owed while its message was refused, or waited in an outbox unticked in the filter, so every upload signed in to the server, listed Sent and filed nothing. The copy is owed once its message went.

Capabilities moved: mail.
