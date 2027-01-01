---
cairn: delta
change: slimmer-bars
---

# Delta: offline-store, calendar, mail

## ADDED Requirements

### Requirement: Delete comes first in a bottom bar
A bar of actions at the bottom of the screen, a selection's or a page's, SHALL start with More when it has one, else with Delete whenever it offers it. A Delete beside More SHALL come right after it.

#### Scenario: Two contacts selected
- GIVEN two contacts selected
- WHEN the bar shows
- THEN Delete is at its start and Merge after it

### Requirement: A bar's icons are bare
The icons at the end of a list's bar SHALL be drawn as the burger is, on no box, whatever their number.

#### Scenario: The contacts' three actions
- GIVEN the contacts list
- WHEN it shows
- THEN birthdays, duplicates and import sit side by side on the bar itself

## MODIFIED Requirements

### Requirement: The bottom bar switches domains
Added: The bar, and every bar of actions taking its place, SHALL be 64dp tall, and taller when the phone's font size needs it, its labels never cut.

### Requirement: The agenda lists or shows the week
The first sentence becomes: The calendar's bar SHALL carry one icon switching between two modes, List and Week, the icon and its label naming the mode it goes to, the mode on kept across restarts, List by default.

#### Scenario: Switching to Week
- GIVEN the List mode, the bar showing the week's icon
- WHEN it is pressed
- THEN the week card shows this week, the bar shows the list's icon, and the mode is still Week after a restart

### Requirement: The mail list selects
The bar's order becomes: delete after asking, read or unread, star or unstar.

## REMOVED Requirements
