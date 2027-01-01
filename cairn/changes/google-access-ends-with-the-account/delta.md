---
cairn: delta
change: google-access-ends-with-the-account
---

# Delta: onboarding

## ADDED Requirements

### Requirement: Removing a Google account ends its access at Google
The confirmation removing an account that holds a Google sign-in SHALL offer, ticked at first, to end the app's access at Google, saying it signs the app out on the user's other devices. Ticked, every Google sign-in of the account SHALL be revoked at Google's revocation endpoint (RFC 7009), by its refresh token or else its access token, before anything is removed; a token Google no longer knows SHALL count as revoked. A revocation that fails SHALL remove nothing and say so. Unticked, or for an account holding no Google sign-in, nothing SHALL be asked of Google.

#### Scenario: Removed offline
- GIVEN a Google account and no network
- WHEN it is removed with the box ticked
- THEN the account stays and a message says its access was not removed
- AND removing it with the box unticked removes it from the phone alone

#### Scenario: Access already removed from Google's page
- GIVEN a Google account whose access its user revoked on their Google account page
- WHEN it is removed with the box ticked
- THEN Google answers `invalid_token` and the account is removed

## MODIFIED Requirements

## REMOVED Requirements
