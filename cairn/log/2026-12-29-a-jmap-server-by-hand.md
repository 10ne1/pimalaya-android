---
cairn: log
change: a-jmap-server-by-hand
date: 2026-12-29
---

# A JMAP server by hand

An address whose domain is hosted elsewhere could not be read from a JMAP server of its owner's: discovery asks the address's domain alone, and the custom settings took IMAP, CardDAV and CalDAV only.

- The custom settings of mail, contacts and calendars gain a protocol row: the domain's own, or JMAP (`OnboardingFlow.pickProtocol`). JMAP takes a URL, a host alone included, built by `Endpoints.jmapUrl` into the same `jmap://` base a discovered session gets, so the capability check, the sending through the session and the storage are the ones discovered JMAP uses.
- It signs in with a password or an API token. OAuth stays with discovery, which knows the resource a grant asks for.
- Picking JMAP drops a server discovery filled in and takes the one another domain's settings hold.

Capabilities moved: onboarding.
