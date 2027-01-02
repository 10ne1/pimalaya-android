---
cairn: delta
change: picker-accounts-fold
---

# Delta

## MODIFIED Requirements

### Requirement: One dialog asks where an item goes
Where a new or moved item goes SHALL be asked in one dialog in every domain: the accounts a message can be sent from, or the address books or calendars that can take the item, under their accounts. Each account SHALL be one row holding its name and a chevron, a tap opening or closing its collections; accounts SHALL start closed, except one alone, which SHALL start open, and SHALL come in the order of their first collection offered. The account holding the collection taken now SHALL name it under its own name. A tap on a collection, or on a sending account, SHALL take it and close the dialog. No line SHALL wrap: one longer than the dialog SHALL scroll sideways on its own, the others standing still. The dialog SHALL NOT open when there is one answer only.

#### Scenario: A new message from several accounts
- GIVEN two accounts that can send, one with an address longer than the dialog
- WHEN the mail list's add button is tapped
- THEN the dialog lists both on one line each, the long one alone scrolling sideways, and a tap on either opens the composer from it

#### Scenario: A new event with two accounts of calendars
- GIVEN two accounts, one of two calendars taking events, the other of one
- WHEN the agenda's add button is tapped
- THEN two rows show, one per account, and no calendar
- AND a tap on the first shows its two calendars under it, and a tap on one of them opens the page on it

### Requirement: A new contact can go to several books
The page of a contact, new or stored, SHALL name every book ticked for it, and a tap there SHALL open the dialog with a tick per subscribed book, taken on OK. An account's row SHALL then hold a box as in a filter panel, ticking all its books or clearing them when all are ticked, without opening the account, and under its name how many are ticked while any is. A new contact SHALL keep one book at least. Saved, it SHALL be one card on an account whose cards belong to several books, its other books there being memberships of that card, and a card of the same `UID` in each book elsewhere.

#### Scenario: Two Google labels
- GIVEN a new contact with Contacts and Seed amis ticked
- WHEN it is saved and synced
- THEN Google holds one person in both, and the next pass sends nothing
