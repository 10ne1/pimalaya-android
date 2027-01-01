---
cairn: change
id: message-actions-at-the-bottom
status: landed
created: 2026-12-31
---

# Every action on a message at the bottom

## Why

The message page has two sets of actions: a bar at the bottom and three icons at the top right. The owner asked on 2026-12-31 for a single one, at the bottom, holding what is used most, the rest under a More button at the far left.

## What

Designed on the canvas on 2026-12-31, the bar's order settled by the owner the same day: https://claude.ai/artifact/UJsQXRtqaiQZ6ufXpqAZLW

- **The bar**: More, Important, Unread, Forward and Reply. The top keeps the back arrow alone.
- **More**: a sheet at the bottom of the screen with Delete, Move, Copy to another mailbox and Add to tasks. Delete is the furthest from the bar, so a second tap on More cannot fall on it.
- **Important**: a toggle, its star filled in the star's colour once set.
- **Unread**: marks the message unread and goes back to the list. A body still being downloaded no longer marks it read behind the user's back.
- **The flags dialog goes**: Important and Unread are in the bar, and a reply already sets the answered marker. Setting that marker by hand is no longer possible.
- **Five actions at most in any bottom bar**, the others under More. The tasks selection held six: Move and Copy go under More.

## Out of scope

- A message in the outbox: Delete, and Send again on one that may have gone, as before.
- Deleting asks first, as before: confirmed by the owner on 2026-12-31.
- What a marker, a move, a copy or a delete writes to the store: unchanged.
