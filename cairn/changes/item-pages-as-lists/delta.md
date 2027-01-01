---
cairn: delta
change: item-pages-as-lists
---

# Delta: offline-store, calendar, tasks

## ADDED Requirements

### Requirement: An item's page acts from its two bars
The contact, entry and task pages SHALL carry Save at the end of the top bar, drawn as the lists' add button (A list adds from its bar) and the composer's Send: one shape, in the accent, a check and the word Save. Delete and Field SHALL stand in that order in one bar at the bottom, Field being Add field to a screen reader. No other button SHALL stand in them but the back arrow. Neither these pages nor the composer SHALL write a title in the top bar. Delete SHALL ask first and SHALL NOT be offered on an item being created, on a merge or on a contact whose conflict is being settled. An entry of a calendar the app cannot write SHALL offer Add field alone, for its links, with no Save, and an entry that cannot be read SHALL offer nothing. While a save or a delete runs, none of them SHALL answer.

#### Scenario: A new contact
- GIVEN the contacts' add button
- WHEN the page opens
- THEN it offers Save at the top and Add field at the bottom, and no Delete

#### Scenario: Deleting a contact held in two books
- GIVEN a contact merged from two addressbooks, open on its page
- WHEN Delete is pressed and confirmed
- THEN both cards are staged for deletion, as from the list's selection

### Requirement: An item's page starts with its collection, then its name
The contact, entry and task pages SHALL start with the book or the calendar the item is kept in. What the item is called SHALL come next: the name on a contact, with the rest of its identity, and the title on an entry or a task, in a section of its own. Every other section SHALL follow.

#### Scenario: Opening an event
- GIVEN an event titled Lunch in the calendar Home
- WHEN its page opens
- THEN its first row is the calendar, Home, and its second the title, Lunch

### Requirement: Leaving an item's page asks before losing a change
Leaving a contact, entry or task page SHALL ask before discarding what was changed on it, whether by the bar's arrow, the system's back, a linked item, a source mail, or a shortcut or widget of the app. It SHALL NOT ask when nothing changed, a value changed and put back included, nor while a save runs.

#### Scenario: A changed phone number
- GIVEN a contact whose phone number was edited on its page
- WHEN the back arrow is pressed
- THEN the app asks whether to discard the change, and Cancel stays on the page with it

#### Scenario: An untouched entry
- GIVEN an entry opened and only read
- WHEN the back arrow is pressed
- THEN the agenda comes back at once

### Requirement: A page takes the list's place at once
Opening or leaving a page (a contact, an entry, a task, a message, the composer, the clarify flow, the weekly review) SHALL swap it with the list at once, animating nothing. The screens raised over the drawer or the whole app (account settings, settings, filters, removed items, account setup) SHALL keep their entrance. The leading button of a contact, entry or task page SHALL be the back arrow.

#### Scenario: Opening a contact
- GIVEN the contacts list
- WHEN a contact is pressed
- THEN the page shows at once, its actions where the bottom navigation stood

## MODIFIED Requirements

### Requirement: A save names itself
Renamed: Save says whether there is something to save.

An item page's Save SHALL be greyed and inert while nothing changed. While a conflict is left to settle it SHALL turn to the error tone, carry the warning glyph in place of the check, and stay inert; once settled it SHALL be offered even when nothing else changed.

#### Scenario: Editing an entry
- GIVEN an entry the user can write
- WHEN its page opens, then its title is changed
- THEN Save is greyed, then offered

### Requirement: An item's page groups its sections into cards
Renamed: An item's page draws its sections as the lists draw their rows.

The contact, entry and task pages SHALL draw their sections on the page's own tone, in no card: the section's icon where the lists have their avatar, beside its first row, the rows' text on the lists' line, a hairline between two rows from their text and one between two sections from edge to edge. A pressed row SHALL be coloured up to the hairlines around it. A section's name SHALL be the content description of its icon and SHALL NOT be written. A section with no row SHALL NOT be drawn. Settings, account setup, the clarify flow and the weekly review SHALL keep their cards.

#### Scenario: A contact with two phones
- GIVEN a contact with two phone numbers
- WHEN its page opens
- THEN one phone icon stands beside the first number, both numbers on the line the lists' names start at

### Requirement: The add-field chooser names each field with its icon
Added: The page's one Add field SHALL offer every field its sections can still take, an alarm where the page edits alarms, and a link where the item can be linked.

#### Scenario: Adding a location
- GIVEN an event with no location
- WHEN Add field is pressed and the location picked
- THEN the location's dialog opens

### Requirement: The entry page lays out four sections
Renamed: The entry page lays out its sections in one order. The order becomes: Calendar, the title, the conflicts an entry has, When, Details, Alarms, then the people and the links it has. Details SHALL show its fields once set or added, and SHALL be away with none. Its last clause on the bar and its mentions of add buttons become: the page's Add field SHALL offer the fields of Details not set yet and an alarm. Alarms SHALL show once the entry has one.

#### Scenario: A new event
- GIVEN the agenda's add button
- WHEN the page opens
- THEN it shows Calendar, its title, and When with its start and end

### Requirement: A task opens on its page
"Until its section's add button reveals it" becomes: until the page's Add field reveals it. The title SHALL leave Details for a section under the calendar (An item's page starts with its collection, then its name).

## REMOVED Requirements
