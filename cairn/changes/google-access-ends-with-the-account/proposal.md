---
cairn: change
id: google-access-ends-with-the-account
status: active
created: 2027-01-02
---

# Removing a Google account ends the app's access at Google

## Why

Removing an account erases its tokens from the phone and says nothing to the server: the refresh token stays valid at Google until its user revokes it from their Google account page. A copy of it taken earlier would still open the mailbox after the user believes they signed out.

## What

- The confirmation of a Google account's removal holds a box, ticked at first: *Also remove access at Google (signs Pimalaya out on your other devices)*. Any other account's confirmation is as before.
- Ticked, the account's Google sign-ins are revoked ([RFC 7009](https://www.rfc-editor.org/rfc/rfc7009), the refresh token, else the access one) before anything is removed. One already ended, which Google answers `invalid_token`, counts as done.
- A revocation that fails removes nothing and says so: the token that ends the access goes with the account, so it could not be tried again. Unticking the box removes the account offline.

Google ends the whole access a user gave the app's project, not one token ([its guide](https://developers.google.com/identity/protocols/oauth2/web-server#tokenrevoke)): every device signed in through it is signed out. That is why it is a choice, and said.

## Left out

- Microsoft: its identity platform publishes no revocation endpoint.
- A server the app registered itself with (Fastmail, Stalwart): its metadata may name a revocation endpoint, which the stored grant does not keep.
- Signing in again, or moving a domain to another server: the account stays.
