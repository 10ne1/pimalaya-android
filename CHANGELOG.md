# Changelog

All notable changes to this project will be documented in this file.

The format is based on [Keep a Changelog](https://keepachangelog.com/en/1.0.0/), and this project adheres to [Semantic Versioning](https://semver.org/spec/v2.0.0.html).

## [Unreleased]

### Added

- Added mail, contacts, calendars, tasks and files in one app, merged across accounts.
- Added IMAP and SMTP, JMAP, Microsoft Graph, the Gmail API, CardDAV, CalDAV, the Google People, Calendar and Tasks APIs, and Microsoft To Do.
- Added automatic setup from an email address or a domain.

  Provider rules, PACC, autoconfig, CardDAV, CalDAV and JMAP discovery, over DNS-over-HTTPS.
- Added a JMAP server entered by hand, for an address whose domain does not name it.
- Added sign-in by password, API token or OAuth 2.0.

  Google and Microsoft clients ship with the app; custom and self-registered clients work too.
- Added a notice before Google's sign-in page, saying which Google data the app accesses.
- Added one Google permission per service, Gmail, Calendar, Contacts and Tasks.

  The calendar one is Google Calendar's full scope; a sign-in from a build asking the narrower pair keeps syncing until the next sign-in.
- Added signing in again, for an account whose password changed or whose sign-in ended.
- Added the end of the app's access at Google when a Google account is removed, a box of the confirmation keeping it.
- Added an offline-first store, pimdir v1 (storage-v1.0.0, sync-v1.0.0, search-v1.0.0), shown at once and written by every action.
- Added incremental sync on every backend, with a three-way merge keeping both sides' edits.
- Added a conflict page for the contacts, entries and tasks edited on both sides.
- Added background sync, and a sync dock showing each step.
- Added a mail download window, older mail loaded on demand.
- Added a setting syncing mail on mobile data too, off by default.
- Added drafts: saved from the composer into the account's drafts mailbox, opened from it to go on writing.

  Filed on the server on IMAP and JMAP accounts; on the phone only with Graph and Gmail. The composer's menu discards a message never saved and deletes a saved draft, which goes to the trash on the server at once, from the list too.
- Added files in the composer, picked from the phone, 25 MB together, saved with the draft and sent with the message. A draft with attachments opens in the composer, from another client too.
- Added forwarding a message with its files, the pictures of its text and the files sent inline included.
- Added the pictures a message carries for its text, and files sent inline, to the reader. Remote pictures still never load.
- Added files shared from other apps, which open a new message with them attached, and `mailto:` links, which open one filled in.
- Added *Send and wait for a reply* to the composer's menu, where only a long press on Send offered it.
- Added autosaving the message being written to the drafts, after a pause in the typing and when the app is left. Leaving the composer asks only when more was typed since, and a no lets that alone go.
- Added the composer's state in its bar: *Draft*, *Not saved* or when it was saved or autosaved, the save button inert with nothing new to save.
- Added the name a JMAP server keeps for an account as its sender name, when none is set in its settings.
- Added the sender's and the recipients' names in the composer, beside their addresses, the recipients' kept by a reply, a draft and the message sent.
- Added the recipients on a draft's row, marked *Draft*, in place of the reader's own address.
- Added sending messages and saved drafts out by themselves, as soon as they are written, on mobile data too.
- Added saying what became of a message sent, while the app is on screen: sent, refused by the server, maybe sent or still waiting.
- Added the synced mailboxes in the drawer, one tap showing each alone, the inbox with its unread count, the drafts with their count. The account's settings choose which carry one, of the unread messages or of all.
- Added keeping the message being written on the phone, moved to the drafts after a crash.
- Added two-way sync with the phone's own contacts and calendars.
- Added a guard holding back a mass deletion made on the phone.
- Added one message list across accounts and mailboxes.
- Added mail by thread: one row per conversation in the list, its messages as a tree on a page of their own, marked or deleted together. *Group by thread* in the settings turns it off.

  Threads are known by the `References` and `In-Reply-To` ids, over messages the phone does not hold too.
- Added a mail search over every field, the body included, with its own query language.
- Added a message reader, attachments opened in another app or saved to a folder.

  A tap on the sender shows every recipient in full, a long list scrolling on its own.
- Added a rich-text composer and an outbox sending each message once.
- Added Deleted items: the mail in every account's trash, to read, restore or delete for good, and the deleted contacts and events the phone still keeps.

  The trash syncs whether the filter ticks it or not, and what is decided there goes out at once, or with the next network.
- Added a merged contact view, with duplicates found, merged or linked.
- Added a vCard 4.0 editor keeping the properties it does not show.
- Added deleting a contact or a task from its own page.
- Added a question before leaving a contact, an entry or a task with unsaved changes.
- Added managing calendars from the account's settings, on Google, Microsoft, JMAP and CalDAV: creating, renaming, recoloring and deleting one, sharing it on Google, or removing someone else's from the list on Google and JMAP.

  A new CalDAV calendar holds events or tasks, which gives a task list to an account whose calendars take events only.

  Each change is sent when saved, and needs a connection. A JMAP calendar shared with you that you are not subscribed to no longer shows. Microsoft has no olive nor violet, which Outlook shows brown and gray.
- Added vCard import and export.
- Added a calendar by week or as a list, repeating events and time zones included.
- Added a Tasks tab with the Getting Things Done lists, a capture from mail and a weekly review.
- Added a Files tab, the phone's folders beside every attachment.
- Added links between messages, contacts, entries and files, some made automatically.
- Added a filter page per list.
- Added accounts that open and close over their collections, in a list's filters and where an item to add is given its calendar or address books.
- Added a Settings page: the week's first day, the lock screen's notifications, hiding the app in recent apps.
- Added private lock-screen notifications, showing only how many messages arrived.
- Added the app's own palette, light and dark, with titles in Bricolage Grotesque.
- Added English and French.
- Added a refusal to send a password or token over an unencrypted connection.
- Added keeping the store and the accounts out of cloud backups and device transfers.
- Added keeping the app's data on uninstall, on Android 10 and later.
- Added Android 8.0 (API 26) as the minimum version.
- Added signed APKs, one per ABI and a universal one, and a bundle for Google Play.

### Changed

- Changed the pages of a contact, an entry and a task to the lists' own look, in no card, Save in the top bar, Delete and Field in one bar at the bottom.

  Field adds one, in place of each section's button. The book or the calendar comes first, then the name or title, which the top bar no longer repeats.
- Changed each list's floating button to a labelled button at the end of its top bar: Message, Contact, Event, Task or Folder.

  The bar no longer repeats the list's title once scrolled, and still counts a selection.
- Changed the choice of an account, a calendar or an address book to one dialog in every list, where a tap picks.

  A new task now asks for its calendar, and a long address scrolls instead of wrapping.
- Changed a new contact to go to several address books at once.
- Changed the composer's cross to an arrow.
- Changed the hint of every search field to Search.
- Removed the transition of the pages opened from a list.
- Changed the navigation bar, the action bars and the main buttons to be less tall, and the top bar's icons to stand on no box.
- Changed the calendar's List and Week buttons to one icon showing the other view.
- Changed a message's actions to one bar at the bottom: More, Important, Unread, Forward and Reply.

  More holds Delete, Move, Copy to another mailbox and Add to tasks. The flags dialog is gone; a reply still marks its message as answered.
- Changed every bar of actions to hold five at most, the others under More, and to start with More or else with Delete.
- Changed the protocol libraries to their io-free versions, the app answering their network requests through its own sockets.
- Changed the text of a failed request's error to the libraries' chain of causes, one level per message; its status and whether it is refused for good stay as they were.
- Changed a redirect of a request that is not safe, a JMAP upload, to fail rather than be followed on its own server.
- Changed a 300, 304 or 305 answer carrying a `Location` to fail with its status rather than as an unexpected redirect.
- Changed a token holding a tab or a DEL character to be refused before anything is sent.
- Changed a password login holding a colon to be refused before anything is sent: HTTP Basic cannot carry it (RFC 7617).
- Changed DNS lookups to match each answer to its question.
- Changed an autoconfig or PACC document fetched from another server to be marked unauthenticated.
- Changed the debug logs to leave request bodies out.
- Changed the minimum Rust version to 1.92.
- Changed the lists to run edge to edge, an unread message marked by a badge on its avatar.

### Fixed

- Fixed a rotation closing the composer when nothing was typed in it yet.
- Fixed *Load more* staying enabled, and doing nothing, after Wi-Fi or the network was lost.
- Fixed an SMTP server typed during setup staying on the page, and with the account, after Mail was switched to JMAP.
- Fixed the browser sign-in at Fastmail over IMAP, CalDAV and CardDAV, refused with `invalid_target`: a grant now names every server it signs in to, and calendars and contacts connect to the host Fastmail publishes.
- Fixed a message moved or deleted into a mailbox the server renamed or deleted meanwhile being lost: the phone keeps that mailbox until the message has left it.
- Fixed a contact edited or deleted on the phone taking with it an edit made elsewhere during the same sync.
- Fixed a contact or an event deleted, then written again while its server answered a listing in several pages, disappearing from the phone.
- Fixed the change of a contact or an event its server failed to answer once being missed for good.
- Fixed an event removing its own every occurrence (`RRULE:FREQ=MINUTELY` beside `EXRULE:FREQ=MINUTELY`), which an invitation is enough to add, holding the sync and the agenda for ever.
- Fixed a connection a stopped request left waiting for its reply being reused, its late reply read as the next request's.
- Fixed an IMAP session failing its next command after an internal error cut one off.
- Fixed the first refresh after adding a Microsoft account walking every folder: the background download now readies it.
- Fixed a Gmail message deleted for good from the trash going back under its other labels instead. One taken out of the trash from another app meanwhile is kept.
- Fixed a change to an IMAP message reaching another one once the server renumbered its mailbox: the mailbox is listed again first, and the change follows its message.
- Fixed a message coming back after it was moved or deleted, when its body had only been downloaded by opening it.
