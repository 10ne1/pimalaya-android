---
cairn: delta
change: a-gmail-erase-asks-the-server
---

# Delta: mail

## ADDED Requirements

## MODIFIED Requirements

### Requirement: A message is deleted into the account's trash
In the paragraph on a message in the trash, the sentence starting "On an account listed account-wide (Gmail, JMAP)" becomes: On an account listed account-wide (Gmail, JMAP), where one id names a message in every mailbox, a removal SHALL take the message out of its mailbox alone unless it is a delete for good: a Gmail label removed, `messages.untrash` out of the trash, `messages.trash` out of `SENT` or `DRAFT` (which Gmail takes no label change of), a JMAP mailbox removed from `mailboxIds`. On Gmail it SHALL be one only when the user deleted that message for good, which the app remembers from the staging to the push; what the store holds of the message in other mailboxes SHALL count for nothing, a message in the trash keeping its labels there. The bridge SHALL then read its labels right before (`messages.get`, minimal format, its units counted), and delete it only while it is filed in the mailbox it is deleted from: one filed elsewhere meanwhile SHALL be kept, and one gone SHALL converge. On JMAP it SHALL be one when the account holds the same server id live in no other mailbox (a Message-ID, which two messages may share, tells nothing).

#### Scenario: A Gmail erase beside a label not listed since
- GIVEN a Gmail message in the trash which the store still holds in Sent, no pass having listed Sent since
- WHEN it is deleted for good and the trash syncs
- THEN Gmail deletes it, and it is under no label any more

#### Scenario: A Gmail erase of a message restored elsewhere
- GIVEN a Gmail message deleted for good on the phone, the sync not run yet
- WHEN it is taken out of the trash from another client, then the phone syncs
- THEN the message is kept on Gmail

#### Scenario: A Gmail restore put back in the trash elsewhere
- GIVEN a Gmail message restored on the phone, its new mailbox listing it before the trash pushed its removal
- WHEN another client puts it back in the trash before that push
- THEN the message is never deleted for good

## REMOVED Requirements
