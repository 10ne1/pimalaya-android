---
cairn: log
change: mail-threads
date: 2027-01-02
---

# Mail by thread

The mail list has one row per thread, with how many messages it holds, where its newest listed message is. A tap opens the thread as a tree of who answered whom, over every message of it the phone holds, sent ones included; the reader leads there too. A selected thread is marked, starred or deleted whole. *Group by thread* in the app's settings turns it off; a search shows message by message.

Threads are joined on every id a message names. `References` was not read at all: every backend's listing asks for it now, and the store keeps it beside `In-Reply-To`, so a thread holds over the messages the phone does not have. The search index, whose own threads stop at such a gap, got two tables for it and is built again once. Replies carry their parent's `References` instead of its `In-Reply-To`.

Two faults of a message in several mailboxes of a JMAP or Gmail account went with it: read in one, it stayed unread in the others until a sync, and deleted from two at once it reached the trash unread, after a refused change.

Capabilities moved: mail, offline-store.
