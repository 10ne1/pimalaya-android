---
cairn: delta
change: filter-accounts-fold
---

# Delta

## ADDED Requirements

### Requirement: An account's collections open and close in the filter panel
In a filter panel's section of collections (mailboxes, calendars, address books, folders), each account SHALL be one row holding a box, its name and a chevron, and under the name how many of its collections are ticked while any is. A tap on the box SHALL tick all the account's collections, or clear them when all are ticked, and SHALL NOT open the account; the box SHALL read partly ticked while some are. A tap on the rest of the row SHALL open or close the account's collections and SHALL tick nothing. Accounts SHALL start closed, except one alone in the section, which SHALL start open. An account opened SHALL stay so while collections are ticked, until the panel is folded.

#### Scenario: Three accounts of a dozen mailboxes
- GIVEN three mail accounts of a dozen mailboxes each
- WHEN the panel's Mailboxes section is opened
- THEN three rows show, one per account, and no mailbox
- AND a tap on one account's name shows its mailboxes under it, the two others still closed

#### Scenario: A closed account ticked whole
- GIVEN an account closed, two of its seven mailboxes ticked, its box partly ticked
- WHEN its box is tapped
- THEN its seven mailboxes are ticked, its row reads 7 of 7, and it is still closed
