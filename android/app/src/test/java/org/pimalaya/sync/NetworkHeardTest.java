package org.pimalaya.sync;

import static org.junit.Assert.assertEquals;
import static org.robolectric.Shadows.shadowOf;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.NetworkCapabilities;
import android.os.Looper;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.TimeUnit;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Clients;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.setup.WrongGrantTest;
import org.pimalaya.ui.Host;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.shadows.ShadowNetworkCapabilities;

/** The screens say what mail waits for as the network changes, for worse too. */
@RunWith(RobolectricTestRunner.class)
public class NetworkHeardTest {
    private WatchedHost host;
    private ConnectivityManager.NetworkCallback watch;

    @Before
    public void setUp() throws Exception {
        FakeAndroidKeyStore.install();
        Context context = RuntimeEnvironment.getApplication();
        host = Robolectric.buildActivity(WatchedHost.class).get();
        java.lang.reflect.Field io = Host.class.getField("io");
        io.setAccessible(true);
        io.set(host, new Parked());

        PimdirDb pimdir = new PimdirDb(context);
        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        pimdir,
                        new CardStore(context, pimdir),
                        new SecureStore(context),
                        new MailStore(context, pimdir),
                        new EventStore(context, pimdir),
                        Clients.real());
        new SyncCoordinator(host, parts, host).resumed();
        watch =
                shadowOf(context.getSystemService(ConnectivityManager.class))
                        .getNetworkCallbacks()
                        .iterator()
                        .next();
    }

    private int heard(boolean metered) {
        NetworkCapabilities capabilities = ShadowNetworkCapabilities.newInstance();
        if (!metered) {
            shadowOf(capabilities).addCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED);
        }
        watch.onCapabilitiesChanged(null, capabilities);
        return changes();
    }

    private int changes() {
        shadowOf(Looper.getMainLooper()).idle();
        return host.changes;
    }

    @Test
    public void everyChangeIsToldOnceAndNoOther() {
        assertEquals("Wi-Fi", 1, heard(false));
        assertEquals("Wi-Fi at another strength", 1, heard(false));
        assertEquals("mobile data", 2, heard(true));
        watch.onLost(null);
        assertEquals("nothing", 3, changes());
        assertEquals("mobile data, held back or not", 4, heard(true));
        assertEquals("Wi-Fi again", 5, heard(false));
    }

    /** The coordinator's host, counting what it is told of the network. */
    public static class WatchedHost extends WrongGrantTest.FlowHost {
        int changes;

        @Override
        public void networkChanged() {
            changes++;
        }
    }

    /** An executor holding its tasks, so nothing reaches the network. */
    private static final class Parked extends AbstractExecutorService {
        @Override
        public void execute(Runnable task) {}

        @Override
        public void shutdown() {}

        @Override
        public List<Runnable> shutdownNow() {
            return new ArrayList<>();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }
}
