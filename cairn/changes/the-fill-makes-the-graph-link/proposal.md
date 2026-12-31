---
cairn: change
id: the-fill-makes-the-graph-link
status: active
created: 2026-12-31
---

# The background fill makes Graph's delta link

## Why

The first pull to refresh after adding a Microsoft account is slow, and only that one (the owner, 2026-12-31). The store of that phone says why: ten folders, 3,946 messages, each folder's delta link made one after the other between 18:09:38 and 18:09:46, during that pull. The next pull, at 18:12, asked for the changes alone.

Graph gives no delta link with a listing by `/messages`: it hands one at the end of the delta's own first pass, which names every message of the folder by id. The first sync does not wait on it, so the pass after pays for it, and that pass is the one the user is looking at. The background fill, which runs in between with nobody waiting, lists the older mail and stops there. A JMAP account has no such cost, its state coming with its first step.

## What

Once every mailbox of a Graph account is whole within its bound, the fill opens for each one holding no link the round a pass would open for it, the inbox and the sent mail first. It is one more step of the fill: the same pool, one job per mailbox, Wi-Fi and the foreground only, stopping on a sync or an error and resuming at the next return, from the page reached.

A pass coming before the fill is done makes the link itself, as today. Should it come while the fill is making it, it waits for that round to end, then asks for the changes since: two walks of one round, each closing it, could otherwise take the messages the other had not read yet for gone.

## Out of scope

Every other backend: their first listing hands their checkpoint. The bridge: the round is the one it already runs.
