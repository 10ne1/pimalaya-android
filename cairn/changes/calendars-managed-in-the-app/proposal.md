---
cairn: change
id: calendars-managed-in-the-app
status: active
created: 2027-01-01
---

# Calendars managed in the app

## Why

The app lists an account's calendars and edits what they hold, but not the calendars themselves: creating, renaming, recoloring, sharing or deleting one takes the provider's own site. An account whose calendars take events only, as Fastmail's do, has no way to get a task list from the phone either.

## What

- **Where**: the account's settings. Its calendars are listed there, one row each, in place of the Subscribed calendars row and the page it opens. A row keeps the switch that says whether the calendar shows and syncs; its name opens the calendar's page. A "+ Calendar" row ends the list.
- **The page**, drawn as a contact's: the back arrow and Save at the top, then name, color and the people it is shared with, then Delete and Person at the bottom.
- **The color**: one tap among the eight hues the lists draw with. A calendar keeps the exact color its server holds until another is picked.
- **Sharing**: an address and one of four roles (see free/busy only, see events, edit events, edit and share), on Google alone for now.
- **A new calendar**: a name and a color. On CalDAV, also a type, events or tasks: a task list is a calendar holding `VTODO` alone.
- **Deleting**: asked first, with how many events go and how many people lose them.
- **A calendar of someone else's**: renamed and recolored for the user alone where the server allows it, and removed from the list, never deleted.
- **Online only**: each change leaves when it is saved, and the page says so when it cannot. Nothing is staged: these are rare, a share cannot be promised offline, and a calendar created offline would need a provisional collection id that every entry put in it would then carry.

## What each server allows

Calls checked in the libraries' sources on 2027-01-01.

| | Create | Rename, recolor | Delete | Share |
|---|---|---|---|---|
| Google (io-gcal) | `calendars.insert` | `calendars.patch` for the name; `calendarList.patch` for the color, and for the name of a calendar of someone else's (`summaryOverride`) | `calendars.delete`; `calendarList.delete` removes from the list | `acl.list`, `insert`, `patch`, `delete`, with `sendNotifications` |
| Microsoft (io-msgraph) | `msgraph_calendar_create` | `msgraph_calendar_update`, the color one of Graph's presets, `hexColor` being read-only | `msgraph_calendar_delete` | missing |
| JMAP (io-jmap) | `Calendar/set` create | `Calendar/set` update | `Calendar/set` destroy with `onDestroyRemoveEvents`; `isSubscribed` removes from the list | later: `shareWith` takes principal ids (RFC 9670), not addresses |
| CalDAV (io-webdav) | `MKCALENDAR`, the component set included | `PROPPATCH` of the name and of Apple's `calendar-color` | `DELETE` | none: no standard the servers share |

## What is missing

- **The bridge**: none of these calls is made today (rust/src/calendar.rs lists calendars only), and a `Calendar` says neither whose it is nor what the user may do with it.
- **io-msgraph**: no `calendarPermissions` endpoint, so no sharing on Microsoft.
- **io-jmap**: no principals, so an address cannot be turned into the id `shareWith` takes.
- **io-webdav**: a calendar's RFC 3744 privileges and owner are not read, so the app cannot tell a calendar shared with the user from one of theirs. Until they are, a CalDAV page offers no Delete: a `DELETE` there could destroy someone else's calendar.

## Left out

- Sharing on Microsoft and JMAP, for the reasons above.
- Google's task lists: they stay listed with their switch, and open no page.
- Time zone, description, default reminders and making a calendar public.
- Sharing a calendar while creating it: the page takes people once the calendar exists.
