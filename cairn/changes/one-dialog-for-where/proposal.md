---
cairn: change
id: one-dialog-for-where
status: landed
created: 2027-01-01
---

# One dialog for where an item goes

## Why

A list's add button asked where the item goes in four ways: mail in a dialog taken at a tap, contacts in one with radio buttons and OK, the agenda and the tasks not at all, their page opening on a calendar that a row then switched in yet another dialog. The owner asked on 2027-01-01 for one.

## What

- **One dialog** (ui/Picker.java), mail's: a tap picks and closes. The add button of the four domains opens it, as do the calendar row of a new entry and of a new task, a batch's Move and Copy, Clarify, an import and a merge.
- **When it opens**: only with a choice to make. An account in view with a default keeps taking its new contacts and events without asking; the page's row reaches the others.
- **Tasks ask too**, the calendar the last one went to first. A capture (the widget, the shortcut) asks nothing: it has to be quick, and its page switches the calendar.
- **No line wraps**: the whole list scrolls sideways when an address is longer than the dialog, its end faded.
- **Mail still asks first**: the account changes what the composer holds, its signature among them, so From stays as picked.
- **A contact goes to several books**, new or stored, ticked in the same dialog with OK. The page names every book ticked.
- **An arrow on the composer**, as on every page: it asks before it loses a draft, and a cross read as a dialog's.

## Left out

An entry or a task in several calendars. The store gives the two copies one identity, and the app does not merge them as it merges contacts: each would show, and an edit would reach one. Fastmail also refuses one UID in two calendars of an account. The owner put it off on 2027-01-01.
