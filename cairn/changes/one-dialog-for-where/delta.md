---
cairn: delta
change: one-dialog-for-where
---

# Delta

## ADDED Requirements

### Requirement: One dialog asks where an item goes
Where a new or moved item goes SHALL be asked in one dialog in every domain: the accounts a message can be sent from, or the address books or calendars that can take the item, each named over its account. A tap on one SHALL take it and close the dialog. No line SHALL wrap: the list SHALL scroll sideways as a whole when a line is longer than the dialog. The dialog SHALL NOT open when there is one answer only.

#### Scenario: A new message from several accounts
- GIVEN two accounts that can send, one with an address longer than the dialog
- WHEN the mail list's add button is tapped
- THEN the dialog lists both on one line each, the list scrolling sideways, and a tap on one opens the composer from it

### Requirement: A new contact can go to several books
The page of a contact, new or stored, SHALL name every book ticked for it, and a tap there SHALL open the dialog with a tick per subscribed book, taken on OK. A new contact SHALL keep one book at least. Saved, it SHALL be one card on an account whose cards belong to several books, its other books there being memberships of that card, and a card of the same `UID` in each book elsewhere.

#### Scenario: Two Google labels
- GIVEN a new contact with Contacts and Seed amis ticked
- WHEN it is saved and synced
- THEN Google holds one person in both, and the next pass sends nothing

## MODIFIED Requirements

### Requirement: A new contact or event goes to the default collection
Its last sentence becomes: Otherwise the app SHALL ask (One dialog asks where an item goes), offering writable collections only, a default first; a single writable one on offer SHALL be taken without asking. The page of a new event SHALL then switch it among every writable calendar of the accounts that are on, whether it was asked for or not.

### Requirement: A calendar entry can be created
The calendar is the one picked, or the default taken without asking, no longer the account's default or the first writable one with a dropdown in a card.

#### Scenario: Several calendars
- GIVEN more than one writable calendar and no default to take
- WHEN a new entry is started
- THEN its calendar is asked for over the list, and the page opens on it, its calendar row opening the same dialog
- AND with only one writable calendar nothing is asked and the row does nothing

### Requirement: Captures go to the calendar last picked
The title stays for what is captured: the widget and the shortcut SHALL open a new task in the calendar the last one went to, else the first, nothing asked. The Tasks list's add button SHALL ask for the calendar when several take tasks, the last one first. A new task's page SHALL switch it in the same dialog, and the sheet adding a mail to the tasks keeps its dropdown.

#### Scenario: A new task among several calendars
- GIVEN two calendars taking tasks, Work and Home, and a task saved into Home
- WHEN the Tasks list's add button is tapped
- THEN the dialog lists Home first, and the page opens on the one tapped
