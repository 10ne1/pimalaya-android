---
cairn: log
change: nothing-to-upload
date: 2027-01-01
---

# No server is asked for a message no upload sends

A message the server had refused, or one in an outbox unticked in the filter, counted as owed: every upload opened a connection to the server to hand over nothing. Only a message a drain would hand over is owed.

Capabilities moved: mail.
