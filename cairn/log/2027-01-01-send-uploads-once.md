---
cairn: log
change: send-uploads-once
date: 2027-01-01
---

# A send asks for one upload, a screen gone for its own

Send let the autosaved draft go out before it queued the message and removed that draft, so the server took a draft only to remove it, and a send refused for its recipient had uploaded one with the composer still open. The upload is asked for once the message is queued.

A screen closed for good while it saved or sent never asked for its upload, which then waited for the next start or sync. It is asked for all the same.

Capabilities moved: mail.
