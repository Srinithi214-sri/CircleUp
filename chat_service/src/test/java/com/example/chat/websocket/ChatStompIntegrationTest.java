package com.example.chat.websocket;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.net.http.WebSocket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionStage;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompFrameHandler;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.messaging.simp.stomp.StompSession;
import org.springframework.messaging.simp.stomp.StompSessionHandlerAdapter;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.example.chat.membership.GroupMembershipClient;
import com.example.chat.message.MessageRequest;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
        "spring.datasource.url=jdbc:h2:mem:chat-stomp;MODE=PostgreSQL;DB_CLOSE_DELAY=-1",
        "spring.datasource.driver-class-name=org.h2.Driver",
        "spring.datasource.username=sa",
        "spring.datasource.password=",
        "spring.jpa.hibernate.ddl-auto=create-drop",
        "spring.flyway.enabled=false",
        "eureka.client.enabled=false",
        "circleup.events.enabled=false",
        "chat.cache.enabled=false",
        "spring.grpc.server.port=0",
        "spring.grpc.client.channel.groups.target=static://localhost:9090",
        "spring.grpc.client.channel.events.target=static://localhost:9093"
})
class ChatStompIntegrationTest {
    private static final KeyPair TEST_KEYS = createKeys();
    private static final Path PUBLIC_KEY_FILE = writePublicKey(TEST_KEYS);

    @LocalServerPort private int port;
    @MockitoBean private GroupMembershipClient membershipClient;

    @DynamicPropertySource
    static void jwtPublicKey(DynamicPropertyRegistry registry) {
        registry.add("spring.security.oauth2.resourceserver.jwt.public-key-location",
                () -> "file:" + PUBLIC_KEY_FILE);
    }

    @Test
    void authorizedStompMemberConnectsSubscribesSendsAndReceivesPersistedMessage() throws Exception {
        UUID groupId = UUID.randomUUID();
        UUID userId = UUID.randomUUID();
        String token = tokenFor(userId, "Alice");
        when(membershipClient.isMember(groupId, userId, token)).thenReturn(true);

        WebSocketStompClient client = new WebSocketStompClient(new StandardWebSocketClient());
        client.setMessageConverter(new JacksonJsonMessageConverter());
        BlockingQueue<String> received = new ArrayBlockingQueue<>(1);
        StompHeaders connectHeaders = new StompHeaders();
        connectHeaders.add("Authorization", "Bearer " + token);

        try {
            StompSession session = client.connectAsync("ws://localhost:" + port + "/chat/ws",
                            new WebSocketHttpHeaders(), connectHeaders, new StompSessionHandlerAdapter() { })
                    .get(5, TimeUnit.SECONDS);
            session.subscribe("/topic/groups/" + groupId, new StompFrameHandler() {
                @Override
                public java.lang.reflect.Type getPayloadType(StompHeaders headers) {
                    return byte[].class;
                }

                @Override
                public void handleFrame(StompHeaders headers, Object payload) {
                    received.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
                }
            });
            session.send("/app/groups/" + groupId + "/chat.send", new MessageRequest("Hello from STOMP"));

            String body = received.poll(5, TimeUnit.SECONDS);
            assertThat(body)
                    .contains("\"groupId\":\"" + groupId + "\"")
                    .contains("\"senderId\":\"" + userId + "\"")
                    .contains("\"senderUsername\":\"Alice\"")
                    .contains("\"messageType\":\"TEXT\"")
                    .contains("\"content\":\"Hello from STOMP\"")
                    .containsPattern("\"id\":[1-9][0-9]*");
            verify(membershipClient, org.mockito.Mockito.times(2)).isMember(groupId, userId, token);
            session.disconnect();
        } finally {
            client.stop();
        }
    }

    @Test
    void twoMembersBothReceiveEachMessageAndHistoryPersistsAfterReload() throws Exception {
        UUID groupId = UUID.randomUUID();
        UUID aliceId = UUID.randomUUID();
        UUID bobId = UUID.randomUUID();
        String aliceToken = tokenFor(aliceId, "Alice");
        String bobToken = tokenFor(bobId, "Bob");
        when(membershipClient.isMember(groupId, aliceId, aliceToken)).thenReturn(true);
        when(membershipClient.isMember(groupId, bobId, bobToken)).thenReturn(true);

        WebSocketStompClient aliceClient = new WebSocketStompClient(new StandardWebSocketClient());
        aliceClient.setMessageConverter(new JacksonJsonMessageConverter());
        WebSocketStompClient bobClient = new WebSocketStompClient(new StandardWebSocketClient());
        bobClient.setMessageConverter(new JacksonJsonMessageConverter());

        BlockingQueue<String> aliceReceived = new ArrayBlockingQueue<>(4);
        BlockingQueue<String> bobReceived = new ArrayBlockingQueue<>(4);
        StompHeaders aliceHeaders = new StompHeaders();
        aliceHeaders.add("Authorization", "Bearer " + aliceToken);
        StompHeaders bobHeaders = new StompHeaders();
        bobHeaders.add("Authorization", "Bearer " + bobToken);

        try {
            StompSession alice = aliceClient.connectAsync("ws://localhost:" + port + "/chat/ws",
                            new WebSocketHttpHeaders(), aliceHeaders, new StompSessionHandlerAdapter() { })
                    .get(5, TimeUnit.SECONDS);
            StompSession bob = bobClient.connectAsync("ws://localhost:" + port + "/chat/ws",
                            new WebSocketHttpHeaders(), bobHeaders, new StompSessionHandlerAdapter() { })
                    .get(5, TimeUnit.SECONDS);

            subscribeRaw(alice, "/topic/groups/" + groupId, aliceReceived);
            subscribeRaw(bob, "/topic/groups/" + groupId, bobReceived);

            alice.send("/app/groups/" + groupId + "/chat.send", new MessageRequest("Hi Bob"));
            String aliceMsgOnAlice = aliceReceived.poll(5, TimeUnit.SECONDS);
            String aliceMsgOnBob = bobReceived.poll(5, TimeUnit.SECONDS);
            assertThat(aliceMsgOnAlice).contains("\"content\":\"Hi Bob\"").contains("\"senderUsername\":\"Alice\"");
            assertThat(aliceMsgOnBob).contains("\"content\":\"Hi Bob\"").contains("\"senderUsername\":\"Alice\"");

            bob.send("/app/groups/" + groupId + "/chat.send", new MessageRequest("Hi Alice"));
            String bobMsgOnAlice = aliceReceived.poll(5, TimeUnit.SECONDS);
            String bobMsgOnBob = bobReceived.poll(5, TimeUnit.SECONDS);
            assertThat(bobMsgOnAlice).contains("\"content\":\"Hi Alice\"").contains("\"senderUsername\":\"Bob\"");
            assertThat(bobMsgOnBob).contains("\"content\":\"Hi Alice\"").contains("\"senderUsername\":\"Bob\"");

            alice.disconnect();
            bob.disconnect();

            HttpRequest historyRequest = HttpRequest.newBuilder()
                    .uri(URI.create("http://localhost:" + port + "/groups/" + groupId + "/messages?limit=20"))
                    .header("Authorization", "Bearer " + aliceToken)
                    .GET()
                    .build();
            HttpResponse<String> historyResponse = HttpClient.newHttpClient()
                    .send(historyRequest, HttpResponse.BodyHandlers.ofString());
            assertThat(historyResponse.statusCode()).isEqualTo(200);
            assertThat(historyResponse.body())
                    .contains("\"content\":\"Hi Bob\"")
                    .contains("\"content\":\"Hi Alice\"");
            assertThat(historyResponse.body().indexOf("\"Hi Bob\""))
                    .isLessThan(historyResponse.body().indexOf("\"Hi Alice\""));
        } finally {
            aliceClient.stop();
            bobClient.stop();
        }
    }

    @Test
    void connectionHasHeartbeatsAndClosesWhenItsTokenExpires() throws Exception {
        RawConnection connection = new RawConnection(port, tokenFor(UUID.randomUUID(), "Alice", 3));

        assertThat(connection.frames.poll(5, TimeUnit.SECONDS))
                .startsWith("CONNECTED")
                .contains("heart-beat:10000,10000");
        assertThat(connection.closeCode.get(10, TimeUnit.SECONDS)).isEqualTo(4001);
    }

    /** A bare WebSocket that says CONNECT and nothing else, to see exactly what the server sends. */
    private static class RawConnection implements WebSocket.Listener {
        private final BlockingQueue<String> frames = new ArrayBlockingQueue<>(20);
        private final CompletableFuture<Integer> closeCode = new CompletableFuture<>();

        RawConnection(int port, String token) throws Exception {
            WebSocket socket = HttpClient.newHttpClient().newWebSocketBuilder()
                    .buildAsync(URI.create("ws://localhost:" + port + "/chat/ws"), this)
                    .get(5, TimeUnit.SECONDS);
            socket.sendText("CONNECT\naccept-version:1.2\nheart-beat:10000,10000\nAuthorization:Bearer "
                    + token + "\n\n\0", true);
        }

        @Override
        public CompletionStage<?> onText(WebSocket socket, CharSequence data, boolean last) {
            frames.offer(data.toString());
            socket.request(1);
            return null;
        }

        @Override
        public CompletionStage<?> onClose(WebSocket socket, int statusCode, String reason) {
            closeCode.complete(statusCode);
            return null;
        }
    }

    private static void subscribeRaw(StompSession session, String destination, BlockingQueue<String> queue) {
        session.subscribe(destination, new StompFrameHandler() {
            @Override
            public java.lang.reflect.Type getPayloadType(StompHeaders headers) {
                return byte[].class;
            }

            @Override
            public void handleFrame(StompHeaders headers, Object payload) {
                queue.offer(new String((byte[]) payload, StandardCharsets.UTF_8));
            }
        });
    }

    private static String tokenFor(UUID userId, String name) throws Exception {
        return tokenFor(userId, name, 60);
    }

    private static String tokenFor(UUID userId, String name, long secondsToLive) throws Exception {
        Instant now = Instant.now();
        JWTClaimsSet claims = new JWTClaimsSet.Builder()
                .subject(name.toLowerCase() + "@example.com")
                .claim("userId", userId.toString())
                .claim("name", name)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(secondsToLive)))
                .build();
        SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
        jwt.sign(new RSASSASigner(TEST_KEYS.getPrivate()));
        return jwt.serialize();
    }

    private static KeyPair createKeys() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }

    private static Path writePublicKey(KeyPair keys) {
        try {
            Path file = Files.createTempFile("circleup-chat-test-public-", ".pem");
            String body = java.util.Base64.getMimeEncoder(64, new byte[] {'\n'})
                    .encodeToString(keys.getPublic().getEncoded());
            Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n" + body + "\n-----END PUBLIC KEY-----\n");
            file.toFile().deleteOnExit();
            return file;
        } catch (Exception exception) {
            throw new ExceptionInInitializerError(exception);
        }
    }
}
