---
cairn: log
change: deleted-show-more-first-tap
date: 2026-12-31
---

# Deleted items first Show more adds 100 rows instead of staying at 100

`DeletedItemsPage.shown` starts empty while `shownOf` defaults to `SHOWN` (100), so `shown.merge(section, SHOWN, Integer::sum)` wrote 100 into an absent entry on the first tap and showed nothing past the 100th row until a second tap.

- `DeletedItemsPage.more` now writes `shown.put(section, shownOf(section) + SHOWN)`, so the first "Show more" tap in mail, contacts or calendar raises the section's visible cap from 100 to 200 at once.

Capability moved: offline-store.
