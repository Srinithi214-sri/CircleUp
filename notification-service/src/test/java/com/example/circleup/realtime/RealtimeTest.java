package com.example.circleup.realtime;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Base64;
import java.util.Date;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.data.redis.connection.stream.MapRecord;
import org.springframework.data.redis.connection.stream.StreamRecords;
import org.springframework.messaging.converter.JacksonJsonMessageConverter;
import org.springframework.messaging.simp.stomp.StompHeaders;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.web.socket.WebSocketHttpHeaders;
import org.springframework.web.socket.client.standard.StandardWebSocketClient;
import org.springframework.web.socket.messaging.WebSocketStompClient;

import com.example.circleup.realtime.call.CallSignalPublisher;
import com.example.circleup.realtime.call.CallSignalRelay;
import com.example.circleup.realtime.delivery.GroupAccessListener;
import com.example.circleup.realtime.delivery.RealtimeStreamListener;
import com.example.circleup.realtime.membership.GroupMembershipClient;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

//Starts the whole app on a random port, with a throwaway key pair to sign tokens the same way
//authentication-service does, and connects to it with a real STOMP client like a browser would.
//
//Fakes: group-service (GroupMembershipClient) and Valkey (the tests call the stream listeners directly,
//and call signals published "to Valkey" come straight back to this copy, as if Valkey had relayed them).
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
abstract class RealtimeTest {

    private static final KeyPair KEYS = newKeyPair();

    @LocalServerPort
    private int port;

    @MockitoBean
    protected GroupMembershipClient groups;

    @MockitoBean
    protected CallSignalPublisher callSignalPublisher;

    @Autowired
    private CallSignalRelay callSignalRelay;

    @Autowired
    protected RealtimeStreamListener realtimeEvents;

    @Autowired
    protected GroupAccessListener groupEvents;

    private WebSocketStompClient stompClient;
    private final List<TestConnection> connections = new ArrayList<>();

    @DynamicPropertySource
    static void publicKey(DynamicPropertyRegistry registry) throws Exception {
        Path file = Files.createTempFile("jwt-public", ".pem");
        file.toFile().deleteOnExit();
        Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
                + Base64.getMimeEncoder().encodeToString(KEYS.getPublic().getEncoded())
                + "\n-----END PUBLIC KEY-----\n");
        registry.add("JWT_PUBLIC_KEY_PATH", file::toString);
    }

    @BeforeEach
    void startClient() {
        stompClient = new WebSocketStompClient(new StandardWebSocketClient());
        stompClient.setMessageConverter(new JacksonJsonMessageConverter());
        //Valkey's part: a published call signal is delivered by "every copy", which here is this one
        doAnswer(call -> {
            callSignalRelay.deliver(call.getArgument(0));
            return null;
        }).when(callSignalPublisher).publish(any());
    }

    @AfterEach
    void stopClient() {
        connections.forEach(TestConnection::disconnect);
        stompClient.stop();
    }

    //Opens a WebSocket and sends CONNECT, with "Authorization: Bearer <token>" unless token is null
    protected TestConnection connect(String token) {
        StompHeaders headers = new StompHeaders();
        if (token != null) {
            headers.add("Authorization", "Bearer " + token);
        }
        TestConnection connection = new TestConnection();
        connection.start(stompClient.connectAsync("ws://localhost:" + port + "/notification/ws",
                new WebSocketHttpHeaders(), headers, connection));
        connections.add(connection);
        return connection;
    }

    //Connects and waits until the server has accepted the connection
    protected TestConnection connected(UUID userId) {
        TestConnection connection = connect(token(userId));
        connection.session();
        return connection;
    }

    //As another service would add it to circleup:realtime-events
    protected void publishRealtimeEvent(String type, String target, String payload) {
        realtimeEvents.onMessage(record(RealtimeStreamListener.STREAM,
                Map.of("type", type, "target", target, "payload", payload)));
    }

    protected static MapRecord<String, String, String> record(String stream, Map<String, String> fields) {
        return StreamRecords.newRecord().in(stream).ofMap(fields);
    }

    static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    static String token(Object userId) {
        return token(userId, Instant.now().plusSeconds(600), KEYS.getPrivate());
    }

    static String token(Object userId, Instant expiresAt) {
        return token(userId, expiresAt, KEYS.getPrivate());
    }

    static String token(Object userId, Instant expiresAt, PrivateKey key) {
        try {
            JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                    .subject("member@example.com")
                    .claim("role", "MEMBER")
                    .claim("name", "User " + userId)
                    .expirationTime(Date.from(expiresAt));
            if (userId != null) {
                claims.claim("userId", userId.toString());
            }
            SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims.build());
            jwt.sign(new RSASSASigner(key));
            return jwt.serialize();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }
}
