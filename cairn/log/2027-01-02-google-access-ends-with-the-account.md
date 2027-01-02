---
cairn: log
change: google-access-ends-with-the-account
date: 2027-01-02
---

# Removing a Google account ends the app's access at Google

The confirmation removing a Google account holds a box, ticked at first: its sign-ins are revoked at Google (RFC 7009), then the account leaves the phone. A failed revocation removes nothing and says so, and a token Google no longer knows counts as revoked. Google ends the access of the whole project, so the user's other devices are signed out too, which the box says.

Left out: Microsoft, which publishes no revocation endpoint, and the servers the app registers itself with, whose endpoint the stored grant does not keep.

Validated by the owner on the phone on 2027-01-02, on a real account: the app left the account's connections page at Google.

Capabilities moved: onboarding.
