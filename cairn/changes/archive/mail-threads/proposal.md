---
cairn: change
id: mail-threads
status: landed
created: 2027-01-02
---

# Mail by thread

## Why

The list shows each message alone. A mailing list's thread of thirty messages is thirty rows among the others, and nothing says which message answers which.

## What

**The list.** One row per thread, where its newest listed message is: that message's sender and date, the subject the thread started under, and how many messages it has. A thread of one is a row as before. A search still shows each message it finds.

**The thread's page.** A tap on a thread opens its messages as a tree, each stepped in under the one it answers, the replies to one by date. It has every message of the account's thread the phone holds, the account's own replies in the sent mail included, whatever the list shows; what is in the trash or the junk only when opened from there. It opens near the first unread message, and a tap reads one. The reader of a message with a thread has a badge opening it.

**The actions.** A thread selected is all its listed messages: marked read, starred or deleted together. Deleting asks first, counting messages.

**The switch.** *Group by thread*, in the app's settings, on by default.

## How threads are known

By the ids messages name, `References` and `In-Reply-To`, never by subject.

- `References` is kept in the store as `In-Reply-To` is, a list of `summary_value` rows of a role of the app's own, `references`, which pimdir's readers pass over. The first id and the nearest 49 of a longer chain are kept. Every mail backend asks for the header with its listing, so a message whose body is not on the phone is threaded too.
- The search index joins a message to one parent (SEARCH §9), so a thread breaks wherever the store lacks a message: below the window, or in a mailbox not synced. Two tables of the app's own in index.db, `mention` and `conversation`, join messages on every id they name, held or not. They are written at the end of each refresh run, in its transaction.
- The index's `extractor` moves on, so it is built again once. Until it is done, and with no index, the list is flat. A message stored before this with no body on the phone has its `In-Reply-To` alone, until it is listed again or its body is read.
- Two messages once joined stay so when the one joining them is deleted.

A reply's `References` are now the parent's own, its `In-Reply-To` standing in only where it has none.

## Copies of one message

A JMAP or Gmail message in several mailboxes is one on the server and several rows in the store. A thread's row acts on all it lists, which brought two faults of a selection of both copies forward: a marker went on the opened copy alone, and the second copy's move to the trash took the first's place, was refused once and lost the read mark. A marker goes on every copy now, and the second copy only leaves its mailbox.

## Left out

- Joining by subject.
- Muting a thread, or moving one whole.
