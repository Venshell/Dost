package com.dost.driver;

import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.concurrent.FutureTask;
import java.util.concurrent.TimeUnit;
import org.junit.Test;
import static org.junit.Assert.*;

public class LocalLinkSizeTest {
    @Test(timeout = 15000) public void fullSizeIconReachesHandler() throws Exception {
        String data = Base64.getEncoder().encodeToString(new byte[2 << 20]);
        byte[] json = ("{\"action\":\"set_floating_icon\",\"params\":{\"image_base64\":\""
                + data + "\"}}").getBytes(StandardCharsets.UTF_8);
        assertEquals(3 << 20, LocalLink.MAX_REQUEST_BYTES);
        String secret = LocalLink.randomHex(32);
        LocalLink server = new LocalLink(secret);
        try (ServerSocket socket = new ServerSocket(0, 2, InetAddress.getByName("127.0.0.1"))) {
            FutureTask<Void> serving = new FutureTask<>(() -> {
                for (int i = 0; i < 2; i++) {
                    try (Socket peer = socket.accept()) {
                        peer.setSoTimeout(5000);
                        server.serve(peer, (method, path, body) -> {
                            assertArrayEquals(json, body);
                            return new LocalLink.Answer(200, new byte[]{1});
                        });
                    }
                }
                return null;
            });
            Thread t = new Thread(serving);
            t.setDaemon(true);
            t.start();
            LocalLink.Answer answer = new LocalLink(secret).call("http://127.0.0.1:" + socket.getLocalPort(),
                    "POST", "/rpc", json, 3000, 5000);
            serving.get(5, TimeUnit.SECONDS);
            assertArrayEquals(new byte[]{1}, answer.body);
        }
    }
}
