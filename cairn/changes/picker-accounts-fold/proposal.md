---
cairn: change
id: picker-accounts-fold
status: landed
created: 2027-01-01
---

# The dialog asking where an item goes groups collections by account

## Why

The dialog asking where an item goes lists every calendar or address book of every account in one run, each over its account. With several accounts of many collections, one cannot find its way in it. A line longer than the dialog also drags the whole list sideways with it, the short ones leaving the screen (owner, 2027-01-01).

## What

- Collections stand under their accounts, which open and close exactly as in a list's filters (filter-accounts-fold): one row per account, its name and a chevron, all closed at first, an account alone open.
- Where several are taken (a contact's address books), an account's row holds the same box as in the filters, ticking or clearing all its books, with how many are ticked under its name. Where one is taken, there is no box, and the account holding the one taken now names it under its own name.
- The accounts come in the order their first collection was offered, so the default, or the calendar the last task went to, still leads.
- Each line scrolls sideways on its own when it is longer than the dialog, the others standing still; a tap on it is still a tap on its row.
- The choice of a sending account stays a plain list: it has nothing to group.

## Left out

- The height running as an account opens: the dialog's window would resize at every step.
- The list of a message's other mailboxes (Move, Copy) and the one a deleted item is restored to: one account each.
