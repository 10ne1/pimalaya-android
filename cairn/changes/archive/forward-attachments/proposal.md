---
cairn: change
id: forward-attachments
status: landed
created: 2027-01-02
---

# A forward takes the attachments along

## Why

Forward leaves the message's files behind and says nothing. The composer holds files now, so nothing is in the way.

## What

**For the user.** Forward opens the composer with every attachment the reader lists for the message, each a row under the subject that a tap opens and the "x" takes off. A reply still takes none. A forward with nothing changed counts as untouched: going back asks nothing and its files go from the phone.

**How a part is taken.** The bridge reads the stored body, checked against its hash, walks it as the reader's list is walked, and writes each listed part into the message's directory (`ComposeFiles`), one at a time.

- As it stands where that works (`part::carried`), under the same rule a draft's part opens by (`draft::attachment`), so a forward saved as a draft always opens in the composer again.
- Where it does not, the part goes as a plain file: what the reader's *Open* hands over, encoded again under its name and type. That covers a name written in 8 bits, a broken or unknown encoding, and text disposed oddly.
- A nested message that is not 7-bit, and a multipart listed as one file, take no encoding. They go as a file of their own bytes, `application/octet-stream`, named `message.eml` when they have no name. Nothing is ever dropped, so there is nothing to tell.
- A message that is itself the file, a single part, gives its `Content-*` fields alone. Its other headers (`Received`, `Bcc`) are no part of the file.

**When the body is not on the phone.** It is fetched first, as an attachment's *Open* does. With no network, or a body that cannot be read, a toast says why and no forward opens. This replaces today's forward of a message not loaded, which holds four header lines and no text. The work is off the main thread; the composer opens only if the reader still shows that message, else the directory goes. A second press meanwhile does nothing.

**Over 25 MB.** All of them come, as with a draft already over it. Only adding is refused.

**The directory on the ways out.** `MessageCompose.choose` can end without opening: no account that sends, or the account picker cancelled. A new message's directory goes then; a kept message's stays, as it is still kept.

## The reader, decided on 2027-01-02

Pictures inside the text (`cid:`) and files sent as `inline`, as Apple Mail sends a PDF, were neither drawn nor listed by the reader, so a forward would have lost them unsaid. The reader shows both now and the forward carries them. The store's records and the attachment mark stay pimdir's. Parts of a signature or an encryption are neither.

An HTML body draws a picture its message carries, out of the stored body; every other address is answered with nothing, so no remote picture loads, as before. What neither a list nor the text shows, an unnamed further text part such as a list's footer, stays unshown.
