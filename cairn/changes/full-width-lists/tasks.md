---
cairn: tasks
change: full-width-lists
---

# Tasks

- [x] Design on the canvas, light and dark, approved by the owner on 2026-12-31
- [x] The unread badge in the shared avatar slot (layout/avatar_slot.xml, ui/AvatarSlot.java), over the check, never dimmed
- [x] The five lists edge to edge (item_message, item_contact, item_event, item_task), one background for every row, the row_card shapes gone
- [x] The 16dp margin on the list header, the section labels and the week card; the settings' labels left where they are
- [x] Tests, seen failing first (ui/ListRowTest.java): the badge sits in the avatar slot, over the check, whole on a row stepping back; the avatar, the text and the hairline start at the same place in every list
- [x] docs/design.md, CHANGELOG
- [x] Device check by the owner (2027-01-01), light and dark: the five lists, a selection, an unread row whose body is not downloaded, the week
- [x] Fold into spec/mail.md and spec/offline-store.md, log
