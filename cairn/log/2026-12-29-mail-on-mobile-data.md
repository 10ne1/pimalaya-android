---
cairn: log
change: mail-on-mobile-data
date: 2026-12-29
---

# Mail on mobile data

On a metered network no mail was listed or downloaded, so a phone away from Wi-Fi showed no new mail and notified none.

- The Settings page gains "Sync mail on mobile data", off by default (`MailNetwork`, read by `SyncCoordinator` and `BackgroundCheck`, which had a test of its own). On, passes, steps, Load more, the bodies behind the list and the background runs take any network.
- Two things stay on Wi-Fi: the older mail's fill, and what a mailbox kept whole holds below its window (`BodyPlan.of`). The body step plans again when the network changes kind.
- The network watch hears any network mail may sync on, and Wi-Fi taking over from mobile data. With the setting on, the dock and the list's footer say they wait for a network, not for Wi-Fi.
- Turning it on runs what was waiting.

Capabilities moved: mail.
