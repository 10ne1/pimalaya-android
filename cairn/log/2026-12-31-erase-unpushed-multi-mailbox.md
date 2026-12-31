---
cairn: log
change: erase-unpushed-multi-mailbox
date: 2026-12-31
---

# Deleting for good before the move to Trash removes every holder on account-wide accounts

On an account listed account-wide (JMAP, Gmail), deleting a message from one mailbox and then deleting it for good from Trash before any sync only withdrew the pending Trash create and left the source mailbox's tombstone behind; when another mailbox of the account also held that server handle live, `MailEngine.pushRemove` saw `heldElsewhere` and only detached it (which a notmuch-backed JMAP server refuses as `forbidden`), leaving the message on the server and in the other mailbox on the phone.

- `MailStager.stageDelete` now runs `stageErase` under `offline.atomically` on account-wide accounts: when the Trash row is an unpushed move (`moveSourceOf != null` and `!isDelivered`), after withdrawing the Trash create it also calls `mutateRemove` on every other collection returned by `offline.liveElsewhere(from[0], from[1], List.of(MailStore.allMailOf(accountId)))` (every live holder and view, leaving out Gmail's hidden All Mail).
- Nothing then holds the handle live elsewhere, so JMAP relocates the message into Trash and destroys it, Gmail destroys it across every label, the further removals settle on 404 without refusing, and all other rows disappear on the phone at once.
- Delivered or landed Trash rows, non-account-wide accounts (IMAP), move leftovers, and restores out of Trash behave as before.

Capability moved: mail.
