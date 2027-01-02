---
cairn: delta
change: forward-attachments
---

## ADDED Requirements

### Requirement: A forward takes the message's files
A forward SHALL attach every file the reader lists for the message and every picture its text draws, in the message's order, each a file of the composer (A message is written with its files). A part SHALL go as it stands where a draft's part may (pimdir Annex A.1, 7-bit, unstructured), and otherwise as a file of its decoded content under its name and media type; a message or a multipart that cannot go as it stands SHALL go as a file of its own bytes, `message.eml` when unnamed. Parts of a signature or an encryption SHALL NOT go, nor the other forms of the text, nor any header of the message itself. A forward SHALL open only once its text and files are read, the body fetched when the phone does not hold it; when they cannot be, the reader SHALL say why and no forward opens. One with nothing changed SHALL be let go with its files, asking nothing. The 25 MB refuse none of them.

#### Scenario: A message with a PDF and a picture in its text
- GIVEN a message drawing a picture in its text, a PDF attached and another sent `inline`
- WHEN it is forwarded
- THEN the recipient gets the picture and both PDFs, byte for byte, each as an attachment

#### Scenario: A forward with no network
- GIVEN a message whose body the phone does not hold, and no network
- WHEN Forward is pressed
- THEN a toast says the message could not be read, and the reader stays

### Requirement: The reader shows what the message carries
An HTML body SHALL draw the pictures the message itself carries and its text names by `cid:` (RFC 2392), out of the stored body, and SHALL load nothing else: any other address is answered with nothing, on top of the blocked network. Beside the attachments the store records, the reader SHALL list the files sent `inline` and the pictures no text draws, each opened as an attachment is; they change neither the attachment mark nor the stand-ins. The body SHALL be the first text part of the message, never a picture before it.

#### Scenario: A document sent inline
- GIVEN a message whose PDF is disposed `inline`, as Apple Mail sends one
- WHEN it is opened
- THEN the PDF is listed by its name and opens, and the row's paperclip is as it was

#### Scenario: A tracking picture beside a logo
- GIVEN an HTML message drawing `cid:logo` and a picture of a web address
- WHEN it is opened
- THEN the logo is drawn, and no request leaves the phone

## MODIFIED Requirements

### Requirement: The reader replies and forwards
The reader SHALL offer Reply and Forward in its bar (The reader leaves the page to the message). Reply SHALL answer everyone on it: the sender, and every other address in its `To` and `Cc`, each once and under its name, the account's own left out; a message the account sent itself answers its recipients. The reply SHALL be sent from the message's account, carry the subject behind one `Re:`, quote the text under a line naming who wrote it and when, and carry `In-Reply-To` and `References` built from the `Message-ID` and `In-Reply-To` the store keeps for the message. Once queued, it SHALL mark the parent `\Answered` where the backend keeps that marker. Forward SHALL open on no recipient, the subject behind one `Fwd:`, and the message's headers over its text, with every file of the message (A forward takes the message's files). A reply SHALL take none.

#### Scenario: Replying to a message with a copy
- GIVEN a message from Ada to the account and Bob, copying Carol
- WHEN Reply is pressed
- THEN the composer goes to Ada and Bob, copies Carol, and the account's own address is on neither line

## REMOVED Requirements

None.
