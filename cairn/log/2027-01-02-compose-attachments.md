---
cairn: log
change: compose-attachments
date: 2027-01-02
---

# The composer attaches files

The composer held no file: a message could not carry one, and a draft with one, written in another client, opened in the reader alone. A paperclip beside the subject now picks files, several at once, each listed with its name and size, opened by a tap and taken off by its cross. They are saved with the draft and sent with the message, come back when the draft is opened again, and outlive a crash, a rotation and the app being stopped under the picker.

A file is kept on the phone as the complete MIME part it is sent as, so a save never encodes it again and another client's part goes back as it came. A composed message crosses to the store as a file moved under its hash, its body never text on the Java side. On the way, the outbox reads its messages one at a time and draws their rows from the headers, a large body is written to a socket in pieces, and a submission waits for its answer by the size of the message: past thirty seconds a large one was parked as maybe sent.

Forwarding a message still leaves its files behind, and a file shared from another app is not taken.

Capabilities moved: mail.
