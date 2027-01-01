---
cairn: change
id: a-gmail-erase-asks-the-server
status: active
created: 2027-01-01
---

# A Gmail erase is the user's, and the server has the last word

## Why

Deleting a Gmail message for good from the trash can take it out of the trash instead: it is back under its other labels on the server. The live test `aDeleteMovesIntoTheTrashThenErases[google-gmail]` failed so on every run of December 2026 (12-14, 12-25 twice, 12-26), and passes over IMAP and Microsoft.

Since 8eee09bc, a removal naming no destination deletes the message only when the store holds its id in no other mailbox, and otherwise only takes it out of the mailbox (`messages.untrash` out of the trash). The rule protects a restore whose target landed first, whose leftover removal reads exactly as an erase. But a Gmail message in the trash keeps its labels while belonging to the trash alone, so a row of Sent, or of a label the filter leaves unticked, that no pass listed since still holds it: the erase is read as that leftover, and the message comes back.

The store cannot tell the two apart, and neither can the server alone: a message restored here, then put back in the trash from another client, carries `TRASH` and was never erased by the user.

## What

- **The user's erase is remembered** when it is staged, per message, beside the store (mail/MailPolicy.java), and forgotten once pushed, when the message is moved out of the trash, or with the account. On Gmail a removal naming no destination deletes for good only when it is one; any other leaves the mailbox alone, whatever the other rows say.
- **The server confirms it.** Right before `messages.delete`, the bridge reads the message's labels (`messages.get`, minimal format, 20 units counted): still in the mailbox it is erased from, it is deleted; filed elsewhere meanwhile, it is kept and nothing is asked; gone, there is nothing left to do.

Every doubt keeps the message: an erase staged by a version before this one is not remembered, so it takes the message out of the trash once, and is made again by hand.

## Out of scope

- JMAP keeps its rule: `mailboxIds` may truly name several mailboxes, and a message in the trash belongs to no other unless it says so. In theory it shares the other half of the fault (a restore whose landed row vanished is read as an erase); nothing was seen, nothing is changed.
- The gap between the read and the delete, a fraction of a second: Gmail has no conditional delete.
- Spam: deleting from it moves into the trash, so no erase comes from it. The label check holds for any mailbox.
