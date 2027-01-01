package org.pimalaya.setup;

import java.util.ArrayList;
import java.util.List;
import org.pimalaya.account.AccountCredential;
import org.pimalaya.account.AccountEntry;
import org.pimalaya.account.Oauth;
import org.pimalaya.client.AccountClient;
import org.pimalaya.client.OauthGrant;
import org.pimalaya.client.Transport;

/**
 * The access an account's Google sign-ins gave the app, ended at Google.
 *
 * <p>Google ends the whole access its user gave the app, not one token: every
 * device signed in through the same client is signed out.
 */
final class GoogleAccess {
    private GoogleAccess() {}

    /** Whether an account holds a Google sign-in. */
    static boolean heldBy(AccountEntry account) {
        return account != null && !credentials(account).isEmpty();
    }

    /**
     * Ends an account's Google sign-ins; on a worker thread, throws on failure.
     *
     * <p>One already ended, from Google's own page say, is no failure.
     */
    static void end(AccountClient client, AccountEntry account) {
        for (AccountCredential credential : credentials(account)) {
            boolean refresh = credential.renewable();
            try (Transport transport = new Transport()) {
                client.revoke(
                        transport,
                        Oauth.GOOGLE_REVOCATION_ENDPOINT,
                        credential.renewal.grant(),
                        refresh ? credential.refreshToken() : credential.secret,
                        refresh);
            }
        }
    }

    /** The credentials Google issued, told by where they renew. */
    private static List<AccountCredential> credentials(AccountEntry account) {
        List<AccountCredential> google = new ArrayList<>();
        for (AccountCredential credential : account.credentials().values()) {
            OauthGrant grant = credential.renewal == null ? null : credential.renewal.grant();
            if (grant != null && Oauth.GOOGLE_TOKEN_ENDPOINT.equals(grant.tokenEndpoint())) {
                google.add(credential);
            }
        }
        return google;
    }
}
