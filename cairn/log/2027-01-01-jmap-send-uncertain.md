---
cairn: log
change: jmap-send-uncertain
date: 2027-01-01
---

# A JMAP send the server cannot tell of waits for the user

A JMAP server handing mail on to another over SMTP may lose that one's answer once the message is in. It had no way to say so that the app read: any failure it answered put the message back in the queue, and the next drain sent it again. A `serverPartialFail`, of the submission or of the whole call, is now read as a send that may have gone: parked as *May have been sent*, its draft kept.

Capabilities moved: mail.
