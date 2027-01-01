---
cairn: change
id: full-width-lists
status: landed
created: 2026-12-31
---

# The lists run edge to edge, unread on the avatar

## Why

Two remarks of the owner on 2026-12-31, on the five lists, the app on a phone:

- The unread dot takes a column of its own before the avatar. Mail alone uses it, yet the five lists share the row, so contacts, agenda, tasks and files keep that column empty.
- The cards grouping the rows cost too much width for what they say. A card ties together a few related things (a settings group, a form's section); a list is scanned, and its section label and hairlines already part it.

The dot has moved before. The owner rejected the gutter on 2026-11-06 because it shifted every list's avatars right, and the mark became a badge on the avatar (redesign-for-the-palette). The brand charter of 2026-12-22 put it back in the gutter with its white cards (brand-charter). This change states the rule that was missing, so it does not come back a third time: no list row reserves a column for a mark.

## What

Designed on the canvas on 2026-12-31 and approved by the owner the same day, over a variant whose rows sat on white bands: https://claude.ai/artifact/UJsQXRtqaiQZ6ufXpqAZLW, the frames Main, MailSelect, Contacts, CalWeek, Tasks and Files.

- **Rows**: edge to edge on the page's own tone, no card, no corner, no gutter. The hairline between two rows starts at the text and runs to the screen's edge; a picked row is the selection grey, edge to edge.
- **Margins**: one, 16dp, for the avatar's disc, the title, the count, the search, the chips, the section labels and the week card. The section labels move closer to their rows.
- **Unread**: a badge on the avatar's top right corner, 10dp in the accent's mark tone, ringed by 2dp of the row's own tone, picked or not. It stays on the check while the row is picked and stays whole on a row stepping back. The sender and the subject stay bold.
- **Cards stay** on settings, account settings, forms, item pages, the review and the week.

## Out of scope

The rows' height, the *Load more* footer, and every page that is not one of the five lists.
