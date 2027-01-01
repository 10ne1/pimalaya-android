package org.pimalaya.mail;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;

/**
 * Which networks mail syncs on: Wi-Fi, and mobile data once turned on.
 *
 * <p>Mobile data stands for every metered network, a phone's hotspot included.
 * The older mail's fill and what a mailbox kept whole holds below its window
 * stay on Wi-Fi either way ({@link #unmetered}).
 */
public final class MailNetwork {
    private static final String KEY = "mobile_data";

    private MailNetwork() {}

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("mail-network", Context.MODE_PRIVATE);
    }

    /** Whether mail syncs on mobile data too; off until turned on. */
    public static boolean onMobileData(Context context) {
        return prefs(context).getBoolean(KEY, false);
    }

    /** Syncs mail on mobile data too, or on Wi-Fi only. */
    public static void setOnMobileData(Context context, boolean on) {
        prefs(context).edit().putBoolean(KEY, on).apply();
    }

    /** Whether the network a context sees is there and not metered. */
    public static boolean unmetered(Context context) {
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        return connected(connectivity) && !connectivity.isActiveNetworkMetered();
    }

    /** Whether mail may sync on the network a context sees. */
    public static boolean allowed(Context context) {
        return onMobileData(context)
                ? connected(context.getSystemService(ConnectivityManager.class))
                : unmetered(context);
    }

    /**
     * Whether a network reaching the internet is there, mobile data included:
     * what the upload of a message written here waits for, whatever mail syncs
     * on.
     */
    public static boolean online(Context context) {
        ConnectivityManager connectivity = context.getSystemService(ConnectivityManager.class);
        NetworkCapabilities network =
                connected(connectivity)
                        ? connectivity.getNetworkCapabilities(connectivity.getActiveNetwork())
                        : null;
        return network != null
                && network.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                && network.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private static boolean connected(ConnectivityManager connectivity) {
        return connectivity != null && connectivity.getActiveNetwork() != null;
    }
}
