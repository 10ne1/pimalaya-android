---
cairn: log
change: send-before-submission
date: 2027-01-01
---

# A send that failed before its submission is tried again

- Over JMAP, a server answering 502 or 503 while the message was still being uploaded, as one restarting does, had it parked as possibly sent. Nothing had been sent: it now stays queued.
- A token that expires between opening the session and the submission is renewed, and the message sent, where the app asked to sign in again.

Capabilities moved: mail.
