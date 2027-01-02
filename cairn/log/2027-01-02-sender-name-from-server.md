---
cairn: log
change: sender-name-from-server
date: 2027-01-02
---

# The sender name is the server's when none is set

An account with no name set sent its mail as the bare address, though its JMAP server had a name for it. A whole mail pass and a first sync now read the identity the address sends as (`Identity/get`) and keep its name beside the one the settings hold, which comes first. It is kept on the phone, so a message written offline has it too. IMAP, Graph and Gmail accounts are asked nothing and stay as they were.

Capabilities moved: mail.
