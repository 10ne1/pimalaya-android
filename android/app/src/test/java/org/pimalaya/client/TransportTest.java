package org.pimalaya.client;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import org.junit.Test;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.SocketTimeoutException;
import java.util.concurrent.CountDownLatch;

/** How long the transport waits for a server. */
public class TransportTest {
    @Test
    public void aReadWaitsAsLongAsItIsTold() throws Exception {
        try (ServerSocket server = new ServerSocket(0, 2, InetAddress.getLoopbackAddress());
                Transport transport = new Transport()) {
            String url = "tcp://127.0.0.1:" + server.getLocalPort();
            CountDownLatch asked = new CountDownLatch(1);
            Thread slow =
                    new Thread(
                            () -> {
                                try (Socket first = server.accept();
                                        Socket second = server.accept()) {
                                    asked.await();
                                    Thread.sleep(300);
                                    second.getOutputStream().write('x');
                                    second.getOutputStream().flush();
                                    second.getInputStream().read();
                                    second.getInputStream().read();
                                } catch (Exception closed) {
                                    Thread.currentThread().interrupt();
                                }
                            });
            slow.start();

            transport.patience(50);
            transport.write(url, new byte[] {1});
            assertThrows(
                    SocketTimeoutException.class, () -> transport.read(url, new byte[1], 1));
            transport.write(url, new byte[] {1});
            transport.patience(20_000);
            asked.countDown();
            assertEquals(1, transport.read(url, new byte[1], 1));
        }
    }

    @Test
    public void aLargeMessageIsGivenLonger() {
        assertEquals(30_000, MailClient.patience(0));
        assertEquals(166_000, MailClient.patience(34_000_000));
    }
}
