---
cairn: change
id: new-button-in-the-bar
status: landed
created: 2026-12-31
---

# The lists' add button in their bar

## Why

The top bar has room since its icons lost their boxes and the item pages took their actions to the bottom. The floating button covers the end of the rows, folds and unfolds while one scrolls, and stands over a bottom bar that holds everything else. The owner asked on 2026-12-31 to move it up, as a labelled button, and to keep the list's name out of the bar so that the actions always have the room.

## What

Designed on the canvas on 2026-12-31 and approved by the owner the same day: https://claude.ai/artifact/UJsQXRtqaiQZ6ufXpqAZLW

- **The button**: at the end of the bar of the five lists, after their icons, in the accent, a plus and what the list adds: Message, Contact, Event, Task, Folder. The owner first tried one word for all five, then a verb per list, and settled on 2027-01-01 on the noun: the plus already says that something is added. It keeps each list's action. A screen reader still says New contact, New message and so on.
- **When it works**: as the floating button did. It leaves the bar while a selection runs. While the filters are open or a sync is on it stays in its place, greyed out and taking no tap: the floating button shrank away then, because it covered them.
- **No list title in the bar**: the large title scrolls away with the rows and nothing replaces it. The bar still counts a selection. The item pages and the composer lost theirs on 2027-01-01 (item-pages-as-lists).
- **What goes with the floating button**: its folding while the list scrolls, its place above the bottom bar, and the room the lists kept under their last row to clear it.

## Out of scope

- The three icons of the contacts: they fit beside the button on a 321dp wide screen, in French too, at the default text size.
