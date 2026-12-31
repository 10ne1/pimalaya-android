---
cairn: log
change: qp-trailing-space
date: 2026-12-31
---

# Encode a trailing space as =20 in quoted-printable bodies

`mail::compose::quoted_printable` wrote a space at the end of a line bare, which every RFC 2045 section 6.7 rule 3 reader strips, turning a signature delimiter `-- ` into `--` and dropping trailing spaces when a draft is reopened.

- `quoted_printable` now writes a space at the end of a line (or the end of the text) as `=20`, keeping every other space bare, keeping all lines within 76 characters and never splitting `=20` across a soft break. Tabs were already encoded as `=09`.

Capability moved: mail.
