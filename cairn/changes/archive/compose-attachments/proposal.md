---
cairn: change
id: compose-attachments
status: landed
created: 2027-01-02
---

# The composer holds attachments

## Why

The composer holds text alone. A draft with a file opens in the reader, where it can neither be changed nor sent, and nothing can be attached to a message at all.

## What

**For the user.** A paperclip at the end of the Subject row opens the phone's file picker, several files at once. Each file is a row under the subject: its name, its size, and an "x" that takes it off; a tap opens it, as the reader does. Files are saved, autosaved, kept over a crash or a rotation, and sent with the message. A draft with files opens in the composer, another client's too, when its text is one the composer can hold; the rest opens in the reader as before.

**A file is its MIME part.** While a message is open each attachment is one file on the phone holding the complete part: its headers and its encoded body. A picked file is encoded once, in Rust, in base64. A draft's part is cut out of the draft as it is, so its name, type, `Content-ID` and charset survive every save. Composing is then the text, the delimiters and those files one after the other.

- `compose` with parts writes `multipart/mixed`: the text, or the `multipart/alternative`, then each part. Its boundary is checked against every part.
- `reopen` takes a `multipart/mixed` whose first part is the text it takes today, or that has no text, and whose every other part is a leaf or a nested message that is disposed `attachment`, or named, or not text. Anything else answers nothing, as today: an unclosed multipart, a further text part that is neither named nor disposed, a nested multipart.
- What is written is 7-bit with CRLF and no line over 998, whatever the draft held: an 8-bit leaf is encoded again in base64, a nested message that is not 7-bit has the draft opened in the reader.

**No message whole in the Java heap as text.** A saved draft crosses the bridge as text inside JSON several times over, which 25 MB of files would not survive. So the bridge composes into a file, `describeMessage` reads its hash and summary, the file is moved into the blob store, pinned meanwhile as a downloaded body is, and the staged add names it (`persisted`) with no body, as a fetch's reply does. The queued submission takes its bytes as an array once.

**Where the files are.** `files/compose/<random>/`, one directory an open message. `Prefill.attachments` is an immutable list of (path, name, type, size); `unsent-message.json` holds it, so a crash, a rotation and a save in flight all read the same files. A part is written under another name, flushed, then renamed, before it is ever listed. Taking a file off the message leaves its part on the disk, for a save in flight and for *No* to bring back. The directory goes on the save thread, after any save, once the message is left or sent; the first screen of a process removes every directory but that of the message kept.

**Picking.**
- The message is kept on the phone before the picker opens, blank too, as Android may stop the app under it; the result then finds the message open again.
- Leaving for our own picker is no leaving of the app: no autosave, which would upload a version for each file picked. The 30 s pause still saves.
- A picked document is copied on a thread of its own, as one in the cloud may take long. Meanwhile its row says so and its "x" cancels. Send and save say to wait for it; going back asks as for any change. The URIs not copied yet are in `Prefill` and in the kept file, so a rotation starts them again.
- 25 MB together at most, said when passed; our server takes 50 MB a message, most others 25 to 35. A draft already over it opens, saves and sends; only adding is refused.

**What compares.** `untouched()`, `reads()` and `isBlank()` count the attachments, by path and in order, so Save, *Not saved*, the question on going back and the autosave follow with no rule of their own.

**Left out.** A forward still leaves its message's files behind. Files shared to the app from another app. Less data per save: every version is uploaded whole once the composer or the app is left, as JMAP imports a message from one blob; a pause with the composer open uploads nothing.
