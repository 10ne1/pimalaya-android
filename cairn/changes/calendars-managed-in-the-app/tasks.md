---
cairn: tasks
change: calendars-managed-in-the-app
---

# Tasks

- [x] Design on the canvas, light and dark: the settings, the page, the color, a person, a new calendar, the deletion, a calendar of someone else's
- [ ] The design approved by the owner

## The screens, and Google

- [x] Bridge: a calendar says whether it is the user's, the primary one, whether it can be renamed, recolored, shared, deleted and removed from the list, and who shares it
- [x] Bridge: create, rename, recolor, delete and remove from the list, each guarded there too
- [x] Bridge: list, add, change and remove the people of a calendar
- [x] The account's settings list the calendars, the Subscribed calendars row gone
- [x] The calendar's page, its color and person dialogs, the deletion
- [x] Every refusal shown on the page, what was typed kept
- [x] A write whose answer was lost: the calendars listed again before anything is sent again
- [x] Tests: the bridge against scripted answers; the page's fields and bars for a calendar owned, primary, shared and read only; a lost answer creating one calendar, not two
- [x] docs/design.md, docs/providers.md, CHANGELOG, English and French strings

## The other backends

- [x] Microsoft: create, rename, recolor and delete, each of the eight hues mapped to one of Graph's presets
- [x] JMAP: create, rename, recolor, delete, and remove from the list (`isSubscribed`), which keeps it off the app's list
- [x] io-webdav: read a calendar's `current-user-privilege-set`, `owner` and `resourcetype`, a creation refused in a 207 told as a refusal
- [x] io-webdav pushed, and rust/Cargo.lock moved to it
- [x] CalDAV: create with its type, rename, recolor and delete
- [x] The page's Type row, for a new calendar on CalDAV
- [x] A CalDAV task list kept out of where events go: a new event, the default calendar, the phone's calendars
- [x] The Subscribed calendars row and the page it opens gone for every account
- [x] Tests, Microsoft and JMAP: the bridge against scripted answers; the page without people, the rights of each, a hue read back
- [x] Tests, CalDAV: the bridge against scripted answers; the page of a calendar of the user's and of someone else's, the Type row, a task list holding no event

## Landing

- [ ] Device check by the owner: a calendar created, renamed, recolored, shared, unshared and deleted on Google, then created and deleted on Microsoft, Fastmail over JMAP and Fastmail over CalDAV, a task list among them
- [ ] Fold into spec/calendar.md and spec/tasks.md, log
