---
cairn: log
change: drawer-folders
date: 2026-12-30
---

# The drawer lists the synced mailboxes

Reaching one mailbox took the filter button, a section, a tick and closing the panel. The drawer named the accounts alone, on the ground that a mailbox entry would be a second view of what the filter narrows. It is now a shortcut to that filter rather than a second view.

- `MailFolders` lists, under each account's card, the mailboxes the account's settings sync, by role then name, the drafts with their count. `MailList.reload` reads them beside the rest of the list, and the drawer is drawn again when they change.
- A tap ticks that mailbox alone in the panel's filter (`MailList.openFolder`), clears the others and the search, and goes to the mail list.
- A mailbox ticked in the panel and no longer synced left an empty list with no pill to clear; it now narrows nothing.

Capabilities moved: mail, offline-store.
