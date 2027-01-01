---
cairn: delta
change: calendars-managed-in-the-app
---

# Delta

## ADDED Requirements

### Requirement: An account's settings list its calendars
The settings of an account covering calendars SHALL list each of them in the color and initial the agenda draws it with, over what sets it apart: the default one, how many people it is shared with, who shares it, or that it is read only. Its switch SHALL say whether the calendar shows and syncs, as the agenda's filter does. A CalDAV calendar holding tasks alone SHALL say so there. Its name SHALL open its page, save for a To Do or Google task list, which has none. Turned on in an account the filter hides, a calendar SHALL show alone, the account's others staying off. A last row SHALL add a calendar. These rows replace the Subscribed calendars row and the page it opened, on every backend. The settings SHALL draw from what the last listing said, offline too, and list the calendars again as they open.

#### Scenario: A calendar turned off
- GIVEN an account with two calendars, both on
- WHEN the switch of one is turned off in the settings
- THEN it leaves the agenda and stops syncing, and the agenda's filter shows it unticked

### Requirement: A calendar is managed on its own page
A calendar's page SHALL be drawn as an item's: the back arrow and Save at the top, Save disabled until something changed, then its name, its color and the people it is shared with, then its actions at the bottom. It SHALL offer only what the server lets the user do with that calendar. Leaving it with changes SHALL ask first, as an item's page does.

#### Scenario: A calendar the user owns on Google
- GIVEN a secondary Google calendar of the user's, shared with two people
- WHEN its page opens
- THEN it shows its name, its color and both people with their role, with Delete and Person at the bottom

#### Scenario: The primary calendar
- GIVEN an account's primary or default calendar, which its server does not let go
- WHEN its page opens
- THEN it offers no Delete

### Requirement: A change to a calendar is sent at once
Creating, renaming, recoloring, sharing, deleting a calendar or removing it from the list SHALL be sent when it is confirmed, and SHALL NOT be staged for a later sync. Offline, or refused by the server, it SHALL change nothing on the phone: the page SHALL stay open with what was typed and say why. A save changing several things SHALL send them one at a time, name, color, then each person; the first refused SHALL stop the rest, and the page SHALL say what was saved and what was not, over what the server then has. Once answered, the account's calendars SHALL be listed again, and the lists, the filter, the default calendar and the phone's calendars SHALL follow at once; a listing read before the change SHALL NOT be written after it. A request whose answer was lost SHALL NOT be sent again before that listing has told whether it landed.

#### Scenario: A save stopped halfway
- GIVEN a calendar whose name, color and people were changed
- WHEN the server takes the name and refuses the color
- THEN no person is sent, the page says the name was saved and why the rest was not, and the next save sends the color and the person alone

#### Scenario: Offline
- GIVEN a phone without a network
- WHEN a new name is saved
- THEN the page says the change needs a connection and keeps the name typed, and the lists keep the old one

#### Scenario: A lost answer
- GIVEN a calendar created on the server, the connection lost before its answer
- WHEN Save is tapped again
- THEN the calendars are listed first, the new one is found, and no second one is created

### Requirement: A calendar's color is one of the eight hues
The color SHALL be picked in one dialog, a tap taking it, among the eight hues the lists draw with, each named. The server's own color SHALL be kept until another hue is picked, and a save that changes something else SHALL NOT send one. Each hue SHALL be sent as one color the app draws in that same hue when it comes back. Graph takes presets alone, whose colors it does not document: each hue SHALL be sent as a preset of its own, and a calendar carrying that preset SHALL be listed in the hue, whatever color Graph states for it. Coral is `lightRed`, amber `lightYellow`, green `lightGreen`, teal `lightTeal`, blue `lightBlue` and pink `lightPink`; olive and violet, which Graph has no preset for, take the nearest of those left, `lightBrown` and `lightGray`, so Outlook shows them brown and gray, and a calendar made brown or gray there shows olive or violet in the app. Any other color of Graph's SHALL be drawn as it states it. A CalDAV color carrying an opacity (`#RRGGBBAA`, as Apple writes it) SHALL be read without it.

#### Scenario: Renaming keeps the color
- GIVEN a calendar whose color on the server is none of the eight hues
- WHEN it is renamed
- THEN its color on the server is unchanged

#### Scenario: A hue on Microsoft
- GIVEN a calendar of the user's on Graph
- WHEN Violet is picked and the page is saved
- THEN Graph is sent `lightGray`, and the calendar is listed again in Violet

### Requirement: A Google calendar is shared by address
On Google, a calendar whose people the user may manage SHALL be shared with an email address under one of four roles: see free/busy only (`freeBusyReader`), see events (`reader`), edit events (`writer`), edit and share (`owner`). Tapping a person SHALL open the same dialog, which SHALL change the role or remove them. Google SHALL be asked to email the person, and the dialog SHALL say so. Each person SHALL be changed or removed by naming them, never by rewriting the list. A rule naming a group, or a role the app does not know, SHALL be shown and left as it is. The calendar's own entry, its owner's and the user's, and a rule naming a domain or everyone SHALL NOT be listed, nor ever changed. Other servers SHALL show no people and no Person action.

#### Scenario: A person added
- GIVEN a calendar of the user's on Google
- WHEN an address is added as See events and the page is saved
- THEN Google holds a `reader` rule for it and emails that person

### Requirement: Deleting a calendar says what goes
Delete SHALL be offered only on a calendar the server says is the user's to delete, and where the server does not say whose it is, SHALL NOT be offered. On Google that is a calendar whose `dataOwner` is the user, `owner` being a role other people can hold, and never the primary one. On Graph it is one whose `owner` is the default calendar's, the address signed in with not always being the one Graph names the user by, which `isRemovable` lets go and which is not the default one. On JMAP it is one of an account of the user's (`isPersonal`), with the right `mayDelete`, and not the default one (`isDefault`). On CalDAV it is one whose `DAV:owner` is the principal signed in, which its server does not mark as shared with the user (`shared` in its `resourcetype`: sabre/dav names the sharee as the owner of what they were shared), and whose `current-user-privilege-set`, when stated, holds `all`, `write` or `unbind`; the server refusing its default calendar (`default-calendar-needed`) SHALL be told as such, the default one not being asked for first. The bridge SHALL read these again and refuse before it deletes. It SHALL ask first, naming the calendar, how many of its events the phone knows, as "at least" when the calendar was not listed to its end or is turned off, and how many people it is shared with, or that it goes for everyone it is shared with where the app cannot list them (Graph, JMAP, CalDAV), a CalDAV task list being told by its tasks; how many changes of it were not sent yet SHALL be told too, an edit just made in the phone's calendar app among them, and they SHALL go with it. Confirmed, the calendar and its events SHALL be deleted on the server, then leave the phone. It SHALL NOT run while a sync does.

#### Scenario: A shared calendar deleted
- GIVEN a Google calendar of the user's with 128 events, shared with two people
- WHEN Delete is tapped
- THEN the question says its 128 events go for good, for the user and for these two people, and nothing is sent until it is confirmed

#### Scenario: A change not sent yet
- GIVEN a calendar of the user's holding an event its server has not got
- WHEN its deletion is confirmed, the question having counted that change
- THEN the calendar leaves the phone with the event, and no later sync sends it

### Requirement: Someone else's calendar is only removed from the list
A calendar shared with the user SHALL offer Remove from list in the place of Delete, asked first, on Google and JMAP. On Graph it SHALL offer neither: Graph documents no way to take one off the list, nor what deleting one does to its owner's calendar. Removing it SHALL leave the calendar, its events and everyone else's access untouched: `calendarList.delete` on Google, `isSubscribed` false on JMAP, which SHALL then keep it off the app's list. A JMAP calendar is someone else's when its account is not the user's, or when its rights let the user neither share nor delete it; one of those the server says the user is not subscribed to SHALL NOT be listed, wherever that was changed, while the user's own, and one the server says nothing of, always are. While the calendar owes its server a change, an edit just made in the phone's calendar app included, it SHALL NOT be removed, and the page SHALL ask for a sync first: the calendar stays on its server, so the change is still due, and a move into it dropped would leave the entry nowhere. Its name and color, where the server keeps them per user, SHALL change for the user alone, and the page SHALL say so along with who shares it. Graph keeps the name alone per user, so its color SHALL NOT be offered there; a calendar Graph names no owner of SHALL offer nothing. CalDAV says neither whether a name or a color is kept per user, nor what a `DELETE` leaves the owner, so someone else's calendar there SHALL offer nothing either, the page saying it is shared with the user.

#### Scenario: Removed from the list
- GIVEN a Google calendar owned by another account, which the user can edit
- WHEN it is removed from the list
- THEN it leaves the phone and the user's Google list, and its owner still has it with every event

#### Scenario: A calendar shared on Microsoft
- GIVEN a calendar another person shares with the user on Graph
- WHEN its page opens
- THEN it says who shares it and that its name is the user's alone, its color cannot be picked, and it offers neither Delete nor Remove from list

#### Scenario: A calendar shared over CalDAV
- GIVEN a CalDAV calendar whose server names another owner, or marks it as shared with the user
- WHEN its page opens
- THEN it says it is shared with the user, and neither its name, its color, Delete nor Remove from list is offered

#### Scenario: A CalDAV server naming no owner
- GIVEN a CalDAV calendar whose server answers no `DAV:owner`, or names no principal to compare it with
- WHEN its page opens
- THEN its name and color change as far as its privileges let them, and Delete is not offered

#### Scenario: A change still due
- GIVEN the same calendar, an event added to it not sent yet
- WHEN its removal is confirmed
- THEN nothing is sent, the calendar stays with the event, and the page says to sync first

### Requirement: A new calendar can hold events or tasks
A new calendar SHALL ask for a name and a color, Save being disabled without a name. On CalDAV it SHALL also ask for its type, events by default: a task list SHALL be created with a component set of `VTODO` alone, a calendar of events with `VEVENT` alone. The type SHALL be set for good: no row shows it once the calendar exists, nor can it change while a creation is in doubt. A calendar taking no event SHALL NOT be offered a new one, be the default of an account, nor be one of the phone's calendars. A CalDAV account whose calendars take no task SHALL say in its settings that a new one of type Tasks would. A server refusing `MKCALENDAR` SHALL be told as a refusal of that server. A new calendar SHALL be on, its account hidden or not, and take no people until it is saved. Its color SHALL be sent right after it is created: refused, the page SHALL stay on the calendar created.

#### Scenario: A task list on a CalDAV account
- GIVEN a CalDAV account whose calendars take events only
- WHEN a calendar of type Tasks is created
- THEN new tasks can go to it, and new events are not offered it
