package org.pimalaya.mail;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.net.NetworkInfo;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowNetworkCapabilities;
import org.robolectric.shadows.ShadowNetworkInfo;

/** Which networks mail syncs on, before and after mobile data is turned on. */
@RunWith(RobolectricTestRunner.class)
public class MailNetworkTest {
    private Context context;

    @Before
    public void setUp() {
        context = RuntimeEnvironment.getApplication();
    }

    /** Puts the phone on a network of a {@link ConnectivityManager} type. */
    private void on(int type) {
        shadowOf(context.getSystemService(ConnectivityManager.class))
                .setActiveNetworkInfo(
                        ShadowNetworkInfo.newInstance(
                                NetworkInfo.DetailedState.CONNECTED,
                                type,
                                0,
                                true,
                                NetworkInfo.State.CONNECTED));
    }

    /** Leaves the phone with no network. */
    private void offline() {
        shadowOf(context.getSystemService(ConnectivityManager.class)).setActiveNetworkInfo(null);
    }

    @Test
    public void mailWaitsForWifiUntilMobileDataIsTurnedOn() {
        on(ConnectivityManager.TYPE_MOBILE);
        assertFalse(MailNetwork.onMobileData(context));
        assertFalse(MailNetwork.allowed(context));

        MailNetwork.setOnMobileData(context, true);
        assertTrue(MailNetwork.allowed(context));
        assertFalse("still metered, so no older mail fills in", MailNetwork.unmetered(context));

        MailNetwork.setOnMobileData(context, false);
        assertFalse(MailNetwork.allowed(context));
    }

    @Test
    public void wifiSyncsMailEitherWay() {
        on(ConnectivityManager.TYPE_WIFI);
        assertTrue(MailNetwork.allowed(context));
        assertTrue(MailNetwork.unmetered(context));

        MailNetwork.setOnMobileData(context, true);
        assertTrue(MailNetwork.allowed(context));
    }

    @Test
    public void noNetworkSyncsNothingEitherWay() {
        offline();
        assertFalse(MailNetwork.allowed(context));

        MailNetwork.setOnMobileData(context, true);
        assertFalse(MailNetwork.allowed(context));
        assertFalse(MailNetwork.unmetered(context));
    }

    /** Gives the active network these capabilities. */
    private void can(int... capabilities) {
        NetworkCapabilities network = ShadowNetworkCapabilities.newInstance();
        for (int capability : capabilities) {
            shadowOf(network).addCapability(capability);
        }
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        shadowOf(connectivity).setNetworkCapabilities(connectivity.getActiveNetwork(), network);
    }

    /** What is sent goes on mobile data whatever mail syncs on. */
    @Test
    public void onlineIsAnyNetworkReachingTheInternet() {
        on(ConnectivityManager.TYPE_MOBILE);
        can(
                NetworkCapabilities.NET_CAPABILITY_INTERNET,
                NetworkCapabilities.NET_CAPABILITY_VALIDATED);
        assertFalse(MailNetwork.allowed(context));
        assertTrue(MailNetwork.online(context));

        can(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        assertFalse("a sign-in page in the way", MailNetwork.online(context));

        offline();
        assertFalse(MailNetwork.online(context));
    }
}
