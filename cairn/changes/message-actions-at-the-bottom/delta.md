---
cairn: delta
change: message-actions-at-the-bottom
---

# Delta: mail, offline-store

## ADDED Requirements

### Requirement: A bottom bar holds five actions at most
A bar of actions at the bottom of the screen, a selection's or a page's, SHALL hold five at most. Past five it SHALL start with More, opening the others in a sheet at the bottom of the screen, each an icon beside its label. Delete, when the sheet holds it, SHALL be its first row, the furthest from the bar. A tap outside the sheet SHALL close it with nothing done, and a tap on a row SHALL close it before the action runs.

#### Scenario: Two tasks selected
- GIVEN two tasks selected
- WHEN the bar shows
- THEN it holds More, Delete, Category, Due and Status, and More offers Move and Copy

#### Scenario: More pressed twice
- GIVEN an open message
- WHEN More is pressed twice in a row
- THEN nothing is deleted and no question to delete is asked

### Requirement: A message is marked unread from the reader
Unread SHALL stage the message's `\Seen` marker off (A message's markers can be written) and go back to the list. The message SHALL stay unread when its body lands after that, until it is opened again.

#### Scenario: The body still on its way
- GIVEN an unread message just opened, its body still being fetched
- WHEN Unread is pressed and the body lands after
- THEN the list shows the message unread, and no write marks it read

## MODIFIED Requirements

### Requirement: The reader leaves the page to the message
The sentences on the bar, from "Every action on the message" to the end of the paragraph on the flags dialog, become: Every action on the message SHALL sit in the bar at the bottom, from left to right: More, Important, Unread, Forward and Reply, the top of the page holding the back arrow alone. More SHALL offer Delete, Move, Copy to another mailbox and Add to tasks, in that order (A bottom bar holds five actions at most). Important SHALL turn the message's `\Flagged` marker, staged as a marker write (A message's markers can be written): its star is outlined, then filled in the star's own colour once the message is important, its label unchanged, a screen reader told which way a tap goes. A message in the outbox SHALL offer Delete, and Send again when its submission may have gone, both in the bar itself. The reader SHALL offer no way to set `\Answered` by hand: a reply sets it (The reader replies and forwards).

#### Scenario: Marking a message important
- GIVEN an open message carrying no `\Flagged`
- WHEN Important is pressed
- THEN the star is filled, the stored placement carries `\Flagged`, and a screen reader says Unmark important

#### Scenario: A message in the outbox
- GIVEN a message of the outbox whose submission may have gone
- WHEN it is opened
- THEN the bar holds Delete and Send again, and no More

## REMOVED Requirements
