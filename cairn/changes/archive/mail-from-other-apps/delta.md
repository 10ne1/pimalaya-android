---
cairn: delta
change: mail-from-other-apps
---

## ADDED Requirements

### Requirement: Files and mail links of other apps open a message
A share of one or several files of any type SHALL open a new message with them attached, its recipients, subject and text those the sharing app gave; a `mailto:` link (RFC 6068) SHALL open one filled with the link's `to`, `cc`, `bcc`, `subject` and `body`, and with the app's extras where the link leaves one empty. Any other field of a link SHALL be ignored, one naming a file above all. The text SHALL be taken as it reads, never as Markdown, and control characters in a subject or an address as spaces. A text shared with no file SHALL open the capture sheet. Nothing SHALL be sent by itself.

It SHALL open in the app's own task, over whatever page is up, and once: a rotation or a return from Recents opens nothing again. A message being written SHALL be settled first as when it is left, *Cancel* dropping the newcomer; while that is asked, a send or a save runs, or a crash's message is recovered, the newcomer SHALL wait, the latest taking the place of one still waiting. With no account that can send, a toast SHALL say so.

A file SHALL be refused, and a toast say how many were, when it is not behind a `content:` address, when it is the app's own, or when it belongs to the phone's contacts or calendars and Android does not say that the sharing app may read it itself (Android 15).

#### Scenario: A photo shared
- GIVEN a message written and not saved
- WHEN a photo is shared with the app from the gallery
- THEN the message is settled first, then a new one opens with the photo attached

#### Scenario: A link naming a file
- GIVEN a page with a link `mailto:ann@example.org?attach=/data/x&subject=Hi`
- WHEN it is pressed
- THEN a message to Ann opens with its subject and no file

## MODIFIED Requirements

None.

## REMOVED Requirements

None.
