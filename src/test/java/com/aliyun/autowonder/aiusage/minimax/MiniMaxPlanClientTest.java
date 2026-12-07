package com.aliyun.autowonder.aiusage.minimax;

import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;

class MiniMaxPlanClientTest {

    private HttpServer server;
    private String baseUrl;
    private AtomicReference<String> lastAuthHeader;
    private AtomicReference<String> lastAcceptHeader;
    private AtomicReference<String> lastMethod;

    @BeforeEach
    void setUp() throws IOException {
        lastAuthHeader = new AtomicReference<>();
        lastAcceptHeader = new AtomicReference<>();
        lastMethod = new AtomicReference<>();
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/ok", exchange -> {
            lastMethod.set(exchange.getRequestMethod());
            lastAuthHeader.set(exchange.getRequestHeaders().getFirst("Authorization"));
            lastAcceptHeader.set(exchange.getRequestHeaders().getFirst("Accept"));
            byte[] bytes = "{\"base_resp\":{\"status_code\":0,\"status_msg\":\"success\"},\"model_remains\":[]}"
                    .getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/slow", exchange -> {
            try {
                Thread.sleep(600);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            byte[] bytes = "{}".getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        });
        server.createContext("/redirect", exchange -> {
            exchange.getResponseHeaders().add("Location", "/ok");
            exchange.sendResponseHeaders(302, -1);
            exchange.close();
        });
        server.start();
        baseUrl = "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @AfterEach
    void tearDown() {
        if (server != null) {
            server.stop(0);
        }
    }

    @Test
    void sendsGetWithBearerTokenAndReadsResponseOnLoopback() {
        MiniMaxPlanProperties props = new MiniMaxPlanProperties();
        props.setAllowInsecureHttp(false);
        MiniMaxPlanClient client = new MiniMaxPlanClient(props);

        MiniMaxPlanClient.MiniMaxHttpResult result = client.fetch(baseUrl + "/ok", "sk-cp-live-secret-1234");

        assertEquals(MiniMaxPlanClient.Status.SUCCESS, result.getStatus());
        assertEquals(200, result.getHttpStatus());
        assertTrue(result.getBody().contains("\"status_code\":0"));
        assertEquals("GET", lastMethod.get());
        assertEquals("Bearer sk-cp-live-secret-1234", lastAuthHeader.get());
        assertEquals("application/json", lastAcceptHeader.get());
    }

    @Test
    void doesNotFollowRedirectsToPreventBearerLeakage() {
        MiniMaxPlanProperties props = new MiniMaxPlanProperties();
        MiniMaxPlanClient client = new MiniMaxPlanClient(props);

        MiniMaxPlanClient.MiniMaxHttpResult result = client.fetch(baseUrl + "/redirect", "sk-cp-live-secret-1234");

        assertEquals(MiniMaxPlanClient.Status.SUCCESS, result.getStatus());
        assertEquals(302, result.getHttpStatus());
        assertNull(lastAuthHeader.get());
    }

    @Test
    void returnsTimeoutWhenUpstreamExceedsReadTimeout() {
        MiniMaxPlanProperties props = new MiniMaxPlanProperties();
        props.setConnectTimeoutMs(1000);
        props.setReadTimeoutMs(150);
        MiniMaxPlanClient client = new MiniMaxPlanClient(props);

        MiniMaxPlanClient.MiniMaxHttpResult result = client.fetch(baseUrl + "/slow", "sk-cp-live-secret-1234");

        assertEquals(MiniMaxPlanClient.Status.TIMEOUT, result.getStatus());
    }

    @Test
    void rejectsNonLoopbackInsecureHttpWithoutMakingNetworkCall() {
        MiniMaxPlanProperties props = new MiniMaxPlanProperties();
        props.setAllowInsecureHttp(false);
        MiniMaxPlanClient client = new MiniMaxPlanClient(props);

        MiniMaxPlanClient.MiniMaxHttpResult result =
                client.fetch("http://api.minimaxi.com/v1/api/openplatform/coding_plan/remains", "sk-cp-secret");

        assertEquals(MiniMaxPlanClient.Status.INVALID_CONFIG, result.getStatus());
    }

    @Test
    void returnsNetworkErrorOnUnreachableLoopbackPort() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        MiniMaxPlanProperties props = new MiniMaxPlanProperties();
        props.setConnectTimeoutMs(1000);
        props.setReadTimeoutMs(1000);
        MiniMaxPlanClient client = new MiniMaxPlanClient(props);

        MiniMaxPlanClient.MiniMaxHttpResult result =
                client.fetch("http://127.0.0.1:" + closedPort + "/remains", "sk-cp-secret");

        assertEquals(MiniMaxPlanClient.Status.NETWORK_ERROR, result.getStatus());
    }
}
