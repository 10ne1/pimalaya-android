---
cairn: delta
change: compose-attachments
---

Folds into `spec/mail.md`.

## ADDED Requirements

### Requirement: A message is written with its files
The composer SHALL attach files picked from the phone, several at once, each listed under the subject with its name and size, a tap opening it and a button taking it off. A file SHALL count as a change like any typed text: for the bar's state, the save button, the question on leaving and the autosave. The files SHALL be kept with the message over a crash, a rotation and the app being stopped under the picker, go with it into the drafts and out with it. While a picked file is being read, its row SHALL say so, its button SHALL cancel it, and a save and a send SHALL ask to wait for it. Files together over 25 MB SHALL be refused, saying so, one the draft already held never. Opening the picker SHALL NOT count as leaving the app.

#### Scenario: A file added to a message
- GIVEN a message with a subject and a text
- WHEN a PDF is attached and the message sent
- THEN the recipient gets the text and the PDF, byte for byte, under its name

#### Scenario: The app stopped under the picker
- GIVEN a new message with nothing typed, the file picker open
- WHEN Android stops the app, then a file is picked
- THEN the composer is open with the file attached

#### Scenario: A file taken off, then let go
- GIVEN a draft with two files
- WHEN one is taken off and the composer left with *No*
- THEN the draft still holds both

### Requirement: A composed message is filed from disk
A message composed with files SHALL be written by the bridge to a file and moved into the blob store under its hash, its body never text on the Java side, and the staged add SHALL name the body filed.

## MODIFIED Requirements

### Requirement: A draft opens in the composer
A tap on a draft SHALL open it in the composer, whichever client wrote it and whichever mailbox lists it, a message it answers marked answered once it is sent. The composer holds text, or Markdown whose HTML part is the one it writes, and files; a draft carrying anything else (other HTML, a further text shown in the message, a nested message that is not 7-bit, another sender) SHALL open in the reader, saying it can only be read, so saving it again never drops a part unsaid. Its files SHALL keep their name, type and bytes over every save. Its recipients SHALL open under their names (A recipient is a chip).

#### Scenario: A draft with an attachment
- GIVEN a draft another client wrote, its text plain, carrying a PDF
- WHEN it is tapped
- THEN the composer holds the text and the PDF

#### Scenario: A draft with other HTML
- GIVEN a draft another client wrote in HTML, carrying a PDF
- WHEN it is tapped
- THEN the reader shows it, saying it can only be read here

## REMOVED Requirements
