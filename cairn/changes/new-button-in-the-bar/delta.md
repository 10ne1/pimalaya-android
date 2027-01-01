---
cairn: delta
change: new-button-in-the-bar
---

# Delta: offline-store, onboarding

## ADDED Requirements

### Requirement: A list adds from its bar
Every list screen's bar SHALL end with one button adding to that list, after the list's own icons and on the rows' end margin, in the accent, a plus and what it adds: Message, Contact, Event, Task, Folder. A screen reader SHALL be told the whole (New message, New contact, New event, New task, New folder). It SHALL stand whole beside the contacts' three icons on a screen 321dp wide at the default text size, in every language of the app. No list SHALL carry a floating button.

It SHALL be away while a selection runs. While the list's filters are open, while the list imports or exports and while a sync holds it (A sync says what it is working on, in every domain), it SHALL stay in its place, greyed out and taking no tap.

#### Scenario: Adding a contact
- GIVEN the contacts list, scrolled or not
- WHEN Contact is pressed
- THEN the page of a new contact opens

#### Scenario: A sync starts
- GIVEN the mail list, no sync running
- WHEN a sync starts, then ends
- THEN Message is greyed out and takes no tap, then works again, without leaving its place

#### Scenario: A narrow phone in French
- GIVEN a screen 321dp wide and the app in French
- WHEN the contacts list shows
- THEN its bar holds the burger, the three icons and Contact, none cut and none over another

## MODIFIED Requirements

### Requirement: A sync says what it is working on, in every domain
"The extended add button SHALL shrink away while it shows, taking no tap, and grow back once it goes and no pass follows at once" becomes: the bar's add button (A list adds from its bar) SHALL be greyed out while the dock shows, taking no tap, and light back once it goes and no pass follows at once.

In the scenario Landing on a new account's mail, the last line becomes: THEN the bar's add button takes no tap before that sync ends, and a dock following within a moment (the fill) keeps it greyed out.

### Requirement: A list opens on a large title
Every list screen SHALL open on a large title naming what it shows over a supporting line counting it, scrolling with the rows. The bar SHALL NOT repeat that title, whether the large one is in sight or not; it SHALL carry the count of a running selection.

#### Scenario: Scrolling the mail list
- GIVEN the mail list at its top
- WHEN it is scrolled past its large title
- THEN the bar shows no title, and its add button stays as it is

#### Scenario: A selection on a scrolled list
- GIVEN the contacts list scrolled past its large title
- WHEN two contacts are selected, then the selection cancelled
- THEN the bar says *2 selected*, then nothing

### Requirement: A list bar carries its actions inline
The first sentence ends: then the list's add button last (A list adds from its bar). The scenario The contacts bar becomes: its bar carries birthdays, duplicates, import/export and the add button after the burger, and its search field, its filter in it, sits under the large title.

### Requirement: Account settings use the shared list header
The first sentence becomes: Account settings SHALL use ListView and the shared ListHeader, the only one to hand its title to its bar: the lists' bar carries none (A list opens on a large title). The last sentence becomes: Scrolling account settings SHALL NOT change the obscured list's bar.

## REMOVED Requirements
