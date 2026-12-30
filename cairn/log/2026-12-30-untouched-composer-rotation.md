---
cairn: log
change: untouched-composer-rotation
date: 2026-12-30
---

# A rotation leaves an untouched composer open

A message nobody typed in is not kept, so a rotation right after Compose, Reply or Forward closed the composer.

- `AppState.untyped` hands it to the screen made anew, still as untouched as it was: no file, and no question when it is left. In the process rather than in the saved state, which a long quote could overflow.

Capabilities moved: mail.
