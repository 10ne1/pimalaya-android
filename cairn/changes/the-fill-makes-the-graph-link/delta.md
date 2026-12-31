---
cairn: delta
change: the-fill-makes-the-graph-link
---

# Delta: mail

## ADDED Requirements

## MODIFIED Requirements

### Introduction
On a Graph mailbox, *whose first pass names the folder's messages by id once, made by the pass after the first chunk* becomes *whose first pass names the folder's messages by id once, made by the background fill once the older mail is listed, or by a pass coming before it*.

### Requirement: A Graph mailbox keeps one unfiltered delta link
The sentence on the first chunk becomes: A first chunk SHALL land without waiting on the delta link: a later round over the scope the store covers SHALL make it, opened by the background fill once the account's mailboxes are whole (Older mail fills in behind), or by a pass coming before it, walking the delta's first pass a page at a time, listing by id and markers the members whose `sentDateTime` lies in the scope, and closing with the link, so what changed or went between the chunk and the link is read there.

#### Scenario: The first chunk does not wait on the link
- GIVEN a Graph inbox of 50,000 messages never listed
- WHEN the first sync fetches it
- THEN its 50 newest are listed by `/messages` and no delta is asked for
- AND the fill, or a pass coming before it is done, names the 50,000 by id once and keeps the link

#### Scenario: The first pull after the fill
- GIVEN a Microsoft account just added, its older mail filled in behind on Wi-Fi
- WHEN the user pulls the mail list for the first time
- THEN each mailbox is asked for its changes since its link, and no folder is walked

### Requirement: Older mail fills in behind
After the sentence on the order of the mailboxes, add: Once a Graph account has no older mail left for a job to take, the fill SHALL make the delta link of each whole mailbox holding none, the inbox and the sent mail first, by the round a pass would open (A Graph mailbox keeps one unfiltered delta link), as a step like any other. A pass meeting that round under way SHALL wait for it to end, then ask for the changes since. No other backend SHALL be asked for more than its older mail.

#### Scenario: Leaving the app while the links are made
- GIVEN the fill making the links of a Graph account's ten folders
- WHEN the app goes to the background after three
- THEN no further link is begun, and the next return makes the seven others

#### Scenario: A pull during the link's round
- GIVEN the fill walking the inbox's delta
- WHEN the user pulls the mail list
- THEN the pass waits for that walk on the inbox, asks for the changes since, and no message is taken for gone

## REMOVED Requirements
