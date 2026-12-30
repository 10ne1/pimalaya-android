package org.pimalaya.setup;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.pimalaya.FakeAndroidKeyStore;
import org.pimalaya.R;
import org.pimalaya.account.PimDomain;
import org.pimalaya.account.SecureStore;
import org.pimalaya.calendar.EventStore;
import org.pimalaya.client.Clients;
import org.pimalaya.contact.CardStore;
import org.pimalaya.mail.MailStore;
import org.pimalaya.pimdir.PimdirDb;
import org.pimalaya.sync.SyncCoordinator;
import org.pimalaya.sync.SyncPasses;
import org.pimalaya.ui.PillField;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;

/**
 * A sending server typed by hand, and mail then read over JMAP.
 *
 * <p>Discovery is skipped, so every section starts on its custom form.
 */
@RunWith(RobolectricTestRunner.class)
public class TypedSendingTest {
    private static final String SMTP = "smtp.example.org";

    private WrongGrantTest.FlowHost host;
    private OnboardingFlow flow;

    @Before
    public void setUp() throws Exception {
        FakeAndroidKeyStore.install();
        Context context = RuntimeEnvironment.getApplication();
        host = Robolectric.buildActivity(WrongGrantTest.FlowHost.class).get();
        host.setTheme(R.style.AppTheme);
        host.setContentView(R.layout.activity_main);
        PimdirDb pimdir = new PimdirDb(context);
        SyncPasses.Parts parts =
                new SyncPasses.Parts(
                        pimdir,
                        new CardStore(context, pimdir),
                        new SecureStore(context),
                        new MailStore(context, pimdir),
                        new EventStore(context, pimdir),
                        Clients.real());
        flow =
                new OnboardingFlow(
                        host,
                        parts,
                        new ArrayList<>(),
                        new SyncCoordinator(host, parts, host),
                        host,
                        new OauthFlow(host, null, host));
        flow.bind();
        flow.open();
        field(flow, "pendingEmail").set(flow, "jane@example.org");
        call("proceed");
    }

    @Test
    public void jmapTakesTheTypedServersPlace() throws Exception {
        call("toggle", card(false));
        call("toggle", card(true));
        PillField server = (PillField) field(card(true), "server").get(card(true));
        server.input.setText(SMTP);
        assertTrue(texts(host.findViewById(R.id.signin_container)).contains(SMTP));

        call("pickProtocol", card(false), true);

        assertFalse(
                "mail sends over the session it reads with",
                texts(host.findViewById(R.id.signin_container)).contains(SMTP));
    }

    /** Mail's reading section, or its sending one. */
    private Object card(boolean sending) throws Exception {
        for (Object card : (List<?>) field(flow, "cards").get(flow)) {
            if (field(card, "domain").get(card) == PimDomain.MAIL
                    && field(card, "sending").getBoolean(card) == sending) {
                return card;
            }
        }
        throw new AssertionError("no such section");
    }

    private static Field field(Object of, String name) throws Exception {
        Field field = of.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private void call(String name, Object... arguments) throws Exception {
        for (Method method : OnboardingFlow.class.getDeclaredMethods()) {
            if (method.getName().equals(name) && method.getParameterCount() == arguments.length) {
                method.setAccessible(true);
                method.invoke(flow, arguments);
                return;
            }
        }
        throw new NoSuchMethodException(name);
    }

    /** Every text a view shows, its children's included. */
    private static List<String> texts(View view) {
        List<String> texts = new ArrayList<>();
        if (view instanceof TextView && view.getVisibility() == View.VISIBLE) {
            texts.add(((TextView) view).getText().toString());
        }
        if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int index = 0; index < group.getChildCount(); index++) {
                texts.addAll(texts(group.getChildAt(index)));
            }
        }
        return texts;
    }
}
