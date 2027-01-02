---
cairn: change
id: mail-from-other-apps
status: landed
created: 2027-01-02
---

# Files shared and mail links open a message

## Why

Sharing a photo does not offer Pimalaya, and a `mailto:` link opens another app. Only text can be shared, which becomes a task.

## What

**For the user.** `ACTION_SEND` and `ACTION_SEND_MULTIPLE` with files of any type open a new message with them attached, the subject and text filled in. `mailto:` links, from a page or an app, open a new message filled in. Text with no file still opens the capture sheet. Nothing is ever sent by itself.

**One way in, one composer.** There is one unsent message (`KeptMessage`), and `MainActivity` is `singleTop`, so a share would start a second one in the other app's task, whose message would take the place of the first's.

- A new activity, `ShareActivity`, takes the three intents. It shows nothing (`Theme.NoDisplay`, no history, not in Recents). It reads the intent, puts what it read into the one place the process holds for it, a later share taking it over, starts `MainActivity` in the app's own task (`NEW_TASK | CLEAR_TOP | SINGLE_TOP`, as a launcher start) and finishes. There is then only ever one `MainActivity`, also for shared text, which is handed on to it as today. A file picker open over the composer closes as cancelled.
- That place, not the intent, is what `MainActivity` reads. So a share is taken once: a rotation, a return from Recents and a restart find nothing in an intent. And no other app can put a message in by naming `MainActivity`, which is exported.
- The right to read the files is granted on to `MainActivity` by that start (`ClipData`, `GRANT_READ`), which holds it while it lives. The copies start as the composer opens.

**When the message opens** (`MessageCompose.take`): asked as the activity resumes, as the composer is left or a send ends, and once `recoverUnsent` is done. Not while a send or a save is under way, a question is open, or the recovery of a crash's message runs: that one reads the file the new message would be kept in. It goes through `open(Prefill)`, so a message still open is asked about first: yes saves it, no lets it go, cancel drops the share. A share leaves it when it opens or is declined, so a rotation or leaving the app under the question asks again. With no account that can send, a toast says so and nothing was copied yet.

**The files.** Copied by `ComposeAttachments.add`, as the picker's: the rows, 25 MB, the waits and the failures are the same. They count as a change, so leaving asks. A message filled by a link or by text alone is as it opened: leaving asks nothing.

**What is refused.** A toast says how many were refused, the message opening with the rest.

- Anything but `content:`.
- Our own provider (`<application id>.files`), in any spelling of its authority, a user id before it included.
- The phone's contacts, calls and calendars: the app may read them and the sharing app may not, so a share could have them attached. Sharing a contact as a card is refused with them, except where Android 15 says the sharing app could read it itself (`ComponentCaller.checkContentUriPermission`).

**The link** (RFC 6068). Recipients are split on `,` before the percent-decoding, which is UTF-8, a `+` staying a plus. `to`, `cc`, `bcc`, `subject`, `body` in any case; the recipients of several fields add up, of a repeated subject or body the first counts. Any other field is ignored, `attach` and `attachment` above all, and so is a file put beside the link. An address is read as if typed, so one that cannot be one is shown as such and refused at the send. Control characters in a subject or address become spaces. An app's `EXTRA_EMAIL`, `EXTRA_CC`, `EXTRA_BCC`, `EXTRA_SUBJECT` and `EXTRA_TEXT` fill what the link leaves empty, as Android's guide has apps send them.

**The text is text.** What a link or an app gives is not Markdown: `a*b*c` stays so in a rich message, whose format is the account's default as for any new message.

**Left out.** `EXTRA_HTML_TEXT`. A share waiting under a question when Android kills the process is lost, the file still being in the app it came from. A contact or an event being edited when a share arrives stays under the composer, as under a capture from the widget today.
