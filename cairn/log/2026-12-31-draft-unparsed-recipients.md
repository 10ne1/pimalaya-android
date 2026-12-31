---
cairn: log
change: draft-unparsed-recipients
date: 2026-12-31
---

# Reopening a draft keeps recipients the address parser takes no address from

`mail::compose` RFC 2047-encoded a non-ASCII recipient together with its trailing comma (and across adjacent non-ASCII recipients), while `mail::draft::addresses` filtered `MimeAddressList::mailboxes()` to `mailbox.address`, dropping any recipient whose header entry parsed without an address (`jösé@example.com`, `"Doe`, `team:`).

- `mail::compose` now encodes each recipient of `To`, `Cc` and `Bcc` on its own (`address_header`), keeping the separating comma outside any encoded word so `mime-rs` splits every recipient cleanly; `From` display names and folding keep working unchanged.
- `mail::draft::addresses` now keeps `mailbox.name` when a mailbox has no `address`, and falls back to the header's decoded text (`MimeHeaderForm::Text`) when the address list yields nothing from a non-blank header.

Capability moved: mail.
