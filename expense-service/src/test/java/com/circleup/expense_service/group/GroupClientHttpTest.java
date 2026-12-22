package com.circleup.expense_service.group;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.circleup.expense_service.exception.GroupServiceUnavailableException;
import com.sun.net.httpserver.HttpServer;

// Runs the real client set-up (JDK HttpClient, timeouts) against a real local HTTP server,
// to check timeouts and refused connections the way they happen in production.
class GroupClientHttpTest {

    private static final UUID GROUP_ID = UUID.fromString("0b6f3a52-1d2e-4c3b-8a9f-1e2d3c4b5a69");
    private static final UUID OWNER_ID = UUID.fromString("1c7a4b63-2e3f-4d4c-9b0a-2f3e4d5c6b7a");
    private static final String TOKEN = "header.payload.signature";

    private static final Duration CONNECT_TIMEOUT = Duration.ofSeconds(1);
    // Spring's read timeout covers the whole exchange, body included
    private static final Duration READ_TIMEOUT = Duration.ofSeconds(1);

    // One server for the whole class. Requests are handled on their own threads, so a
    // deliberately slow answer in one test cannot hold up the next test's request.
    private static HttpServer server;
    private static ExecutorService handlerThreads;
    private static final AtomicReference<String> receivedAuthorization = new AtomicReference<>();
    private static final AtomicReference<String> receivedPath = new AtomicReference<>();
    private static volatile long responseDelayMillis;

    @BeforeAll
    static void startServer() throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        handlerThreads = Executors.newCachedThreadPool();
        server.setExecutor(handlerThreads);
        server.createContext("/groups", exchange -> {
            receivedAuthorization.set(exchange.getRequestHeaders().getFirst("Authorization"));
            receivedPath.set(exchange.getRequestURI().getPath());
            sleep(responseDelayMillis);

            byte[] body = """
                    {"groupId":"%s","groupOwnerId":"%s",
                     "members":[{"userId":"%s","role":"OWNER"}]}
                    """.formatted(GROUP_ID, OWNER_ID, OWNER_ID).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "application/json");
            try {
                exchange.sendResponseHeaders(200, body.length);
                try (OutputStream out = exchange.getResponseBody()) {
                    out.write(body);
                }
            } catch (IOException clientGaveUp) {
                // expected when the client timed out first
            }
        });
        server.start();

        // The first request in a fresh JVM pays for loading the HTTP client and Jackson, which
        // can take longer than the short timeouts below; get that out of the way once.
        new GroupClient(GroupServiceClientConfiguration.restClient(new GroupServiceProperties(
                serverUrl(), Duration.ofSeconds(30), Duration.ofSeconds(30))))
                .getGroup(GROUP_ID, TOKEN);
    }

    @AfterAll
    static void stopServer() {
        server.stop(0);
        handlerThreads.shutdownNow();
    }

    @BeforeEach
    void resetServer() {
        responseDelayMillis = 0;
        receivedAuthorization.set(null);
        receivedPath.set(null);
    }

    private static GroupClient clientFor(String url) {
        return new GroupClient(GroupServiceClientConfiguration.restClient(
                new GroupServiceProperties(url, CONNECT_TIMEOUT, READ_TIMEOUT)));
    }

    private static String serverUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    @Test
    void sendsTheCallersTokenOverRealHttp() {
        GroupView group = clientFor(serverUrl()).getGroup(GROUP_ID, TOKEN);

        assertThat(group.groupOwnerId()).isEqualTo(OWNER_ID);
        assertThat(receivedAuthorization.get()).isEqualTo("Bearer " + TOKEN);
        assertThat(receivedPath.get()).isEqualTo("/groups/" + GROUP_ID);
    }

    @Test
    void aSlowAnswerTimesOutAndFailsClosed() {
        responseDelayMillis = READ_TIMEOUT.toMillis() * 5;

        long started = System.nanoTime();
        assertThatThrownBy(() -> clientFor(serverUrl()).getGroup(GROUP_ID, TOKEN))
                .isInstanceOf(GroupServiceUnavailableException.class);
        long tookMillis = Duration.ofNanos(System.nanoTime() - started).toMillis();

        // Gave up at the read timeout rather than waiting for the slow answer
        assertThat(tookMillis).isLessThan(responseDelayMillis);
    }

    @Test
    void aRefusedConnectionFailsClosed() throws IOException {
        int closedPort;
        try (ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            closedPort = socket.getLocalPort();
        }

        assertThatThrownBy(() -> clientFor("http://127.0.0.1:" + closedPort).getGroup(GROUP_ID, TOKEN))
                .isInstanceOf(GroupServiceUnavailableException.class);
    }

    private static void sleep(long millis) {
        try {
            Thread.sleep(millis);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
