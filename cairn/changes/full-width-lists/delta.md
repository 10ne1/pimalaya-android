---
cairn: delta
change: full-width-lists
---

# Delta: offline-store, mail

## ADDED Requirements

### Requirement: No list row reserves a column for a mark
A row of a list SHALL start with its avatar, its disc 16dp from the screen's edge, on the same line in the mail, contacts, agenda, tasks and files lists. A mark only some rows or some lists carry, the unread one among them, SHALL be drawn on the avatar or at the end of the line it describes, and SHALL NOT take a column of its own nor move the avatar or the text of any row.

#### Scenario: The same line in every list
- GIVEN the mail list and the contacts list
- WHEN the user goes from one to the other
- THEN the avatars and the texts start at the same distance from the edge

#### Scenario: An unread row between two read ones
- GIVEN an unread message between two read ones
- WHEN the mail list is shown
- THEN the three avatars and the three senders start on the same lines

## MODIFIED Requirements

### Requirement: A list groups its rows into cards
Renamed: A list groups its rows under section labels.

Every list screen SHALL group its rows under a section label: mail by the day a message arrived, contacts by their letter with conflicts first under a label of their own, the agenda by the day an entry starts. The rows SHALL run from one edge of the screen to the other on the page's own tone, in no card, a hairline parting the rows of one section, from their text to the screen's edge. The title, the count, the search, the chips, the labels and the week card SHALL share the avatars' 16dp margin. Pressing a contacts letter label SHALL select that section, or clear it when it is all selected.

#### Scenario: Two days of mail
- GIVEN messages from today and from yesterday
- WHEN the mail list is shown
- THEN today's sit under Today and yesterday's under Yesterday, each row as wide as the screen

### Requirement: The contacts list selects like mail
A long press on a contact SHALL start a selection, its disc turning into an ink one under a check and its row, from edge to edge, into the grey of what is picked, with no checkbox on the row.

#### Scenario: Selecting a contact
- GIVEN the contacts list
- WHEN a contact is long pressed
- THEN its disc shows a check, its row turns grey and the bar shows the count

### Requirement: The three lists share one row
The first sentence becomes: A contact row and an agenda row SHALL take the mail row's shape: a disc, then three lines, a hairline parting the rows of a section.

### Requirement: The app draws in its own palette
The last sentence becomes: Cards SHALL be white with a hairline on a paper page, a list's rows SHALL sit on the page itself, and a page where a message is read or written SHALL be white whole.

### Requirement: A row's trailing marks sit on the line they describe
A message row SHALL carry a badge on its avatar's top right corner while unread, in the accent's mark tone inside a ring of the row's own tone, its sender and subject in bold; lead the sender's line with the replied mark and end it with the time; end the subject's line with its marks read from the edge inwards (a paperclip while it carries an attachment, a star shown only while it is important); and name the mailbox and account on the third line. The badge SHALL stay on the check that stands in the avatar's place while the row is picked. The star SHALL be a mark, filled in yellow whatever the theme's accent and edged in ochre on the light theme, not a button. A row whose body is not on the phone SHALL step back, its sender and subject in the secondary tone and its avatar at 70%, its badge whole. A hairline SHALL part the rows of one section.

#### Scenario: A row with a long subject
- GIVEN a subject wider than the row
- WHEN it is drawn
- THEN it ellipsizes and its marks keep their place at the end of that same line

#### Scenario: A row with markers
- GIVEN an unread message that was replied to, marked important and carrying an attachment
- WHEN it is drawn
- THEN the badge stands on the avatar's top right corner, the sender's line opens with the replied mark and ends with the time, and the subject's line ends with the yellow star and the paperclip

#### Scenario: Picking an unread message
- GIVEN an unread message
- WHEN it is long pressed
- THEN its avatar turns into a check, the badge still on it, ringed in the grey of the picked row

## REMOVED Requirements
