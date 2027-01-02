---
cairn: log
change: mail-threads-review
date: 2027-01-02
---

# The mail threads, reviewed

Fixes of a review of `mail-threads`, and of older code deleting a whole thread leans on. Moved: `mail`.

- Deleting: a message restored before a sync comes back in every mailbox it was deleted from, and is never destroyed through the one left out. Two accounts holding one message move it each on its own. A removal knows the message shown elsewhere by the server's id, not its Message-ID, which two messages may share. A second copy deleted once the trash holds the first is not shown there twice.
- The list and the thread: a thread taken out of a selection of all stays out when a reply arrives. A thread leaves out its trash where a view of the account lists it. The question before a delete counts the drafts.
- The composer: a send outlives its screen, its message kept until it is queued. A draft being sent is not opened again, and one opened from its thread leads back there.
