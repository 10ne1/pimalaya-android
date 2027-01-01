---
cairn: change
id: slimmer-bars
status: landed
created: 2026-12-31
---

# Slimmer bars, bare icons at the top, Delete at the start of the bottom ones

## Why

Remarks of the owner on 2026-12-31, the app on a phone:

- The wide button closing a page (Continue) and the bottom navigation are too tall.
- The boxes grouping the icons at the top right are not pretty; the burger, a bare icon, is.
- Delete moves from one bottom bar to the next. It should always be at the far left.

## What

Designed on the canvas on 2026-12-31 and approved by the owner the same day: https://claude.ai/artifact/UJsQXRtqaiQZ6ufXpqAZLW

- **The wide button**: 48dp tall, from 56dp.
- **The bottom navigation and every bar in its place**: 64dp tall, from 80dp, or taller when the phone's font size needs it.
- **The top right icons**: bare, 40dp, on the burger's shape, with no box, on every list.
- **The calendar's two modes**: one icon, showing the mode a tap goes to.
- **Delete**: first in every bottom bar, after More when the bar has one (message-actions-at-the-bottom).

## Out of scope

The message page's icons at the top right, and how many actions a bottom bar holds at most: message-actions-at-the-bottom.
