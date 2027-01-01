---
cairn: log
change: send-status-kept
date: 2027-01-01
---

# A failed send keeps the server's status

Over JMAP, Graph and Gmail the status of a failed submission was dropped on its way to the app. A server's error was still called a lost connection, and a sign-in refused at the submission was retried, not shown as the user's to mend.

Capabilities moved: mail.
