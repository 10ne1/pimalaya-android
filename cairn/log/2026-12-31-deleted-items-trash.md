---
cairn: log
change: deleted-items-trash
date: 2026-12-31
---

# Deleted items is the server's trash

Deleted items listed what the phone's store kept of a deleted mail, which only an IMAP account could restore, and deletes for good from an unticked trash waited there without end: no pass took that mailbox.

- The page has three sections: Mail, the trash of every account that is on, then Contacts and Calendar as before. A tap on a mail offers to read it, restore it or delete it for good, offline too.
- The trash syncs ticked or not, headers alone, and stays out of the mail list and the drawer while unticked.
- A restore asks for no mailbox. A JMAP server may file the message elsewhere than asked, so the row staged for it is withdrawn when the mailbox's next listing does not name it.
- A delete for good and a restore go out at once, as drafts do. The mailboxes that last held the message are listed first, so one that holds it no more does not turn the delete into a mere removal from the trash.
- A JMAP message deleted twice before a sync is moved to the trash, then destroyed: a server may refuse a destroy anywhere else, and the refusal used to hold the row for good. A mailbox that is a view (all mail, flagged, important) no longer counts as holding a message. The bridge used to drop those three roles of a JMAP roster, so a delete for good of a message a ticked *all mail* listed too would only have taken it out of the trash.
- A restore or a second delete staged before the first move went takes that move back, which the engine cannot do for a message held as headers.
- The phone's copy of a mail its server holds no more is purged when a mail pass ends, so a purge on demand is for contacts and events. Restoring a mail from such a copy, which IMAP alone had, is gone with it.
- A body fetched by opening a message is agreed with its server at once. It used to read as an edit of the message, which JMAP takes none of, so moving or deleting a message opened that way was undone by the next sync without a word; in the trash, whose bodies are never fetched ahead, that was every message read there.
- On its first start this version takes back the deletes for good still waiting, before anything syncs: they were asked for long ago and never carried out.

Capability moved: mail, offline-store.
