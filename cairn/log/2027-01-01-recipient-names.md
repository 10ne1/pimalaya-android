---
cairn: log
change: recipient-names
date: 2027-01-01
---

# Recipients keep their names

The composer held addresses alone: a reply dropped everyone's name, and so did opening a draft and saving it again.

- `Recipient` (Java) and `mail::recipient` (Rust) read and write one address field, `Name <address>`, comma separated, a name in quotes where it holds the list's own characters. The fields, the message kept on the phone and the JSON over the bridge stay strings, so a message an older version kept still opens.
- A chip shows the name and the address. Backspace takes the address back, and its name returns if the address stays. A pasted list with names splits at its recipients.
- `compose` writes a name as atoms, a quoted string or encoded words. A sender's name goes the same way: one with a comma made two senders of the `From` header.
- `reopen` and `parse` hand the names over, and a reply keeps them, one entry for each address.
- A name given to what is no address is left out of the header, where it would have made it parse as one.

Capabilities moved: mail.
