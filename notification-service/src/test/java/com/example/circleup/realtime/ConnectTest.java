package com.example.circleup.realtime;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

import org.junit.jupiter.api.Test;

//CONNECT: only a valid token from authentication-service gets a connection
class ConnectTest extends RealtimeTest {

    @Test
    void connectsWithAValidToken() {
        TestConnection connection = connect(token(UUID.randomUUID()));

        assertThat(connection.session().isConnected()).isTrue();
    }

    @Test
    void rejectsAConnectionWithoutAToken() {
        TestConnection connection = connect(null);

        assertThat(connection.awaitError()).contains("Log in first");
    }

    @Test
    void rejectsAnExpiredToken() {
        //More than a minute ago: Spring allows 60 seconds of clock difference between servers
        TestConnection connection = connect(token(UUID.randomUUID(), Instant.now().minusSeconds(3600)));

        assertThat(connection.awaitError()).contains("expired or is not valid");
    }

    @Test
    void rejectsATokenSignedWithAnotherKey() {
        String forged = token(UUID.randomUUID(), Instant.now().plusSeconds(600), newKeyPair().getPrivate());

        assertThat(connect(forged).awaitError()).contains("expired or is not valid");
    }

    @Test
    void rejectsATokenWithoutAUserId() {
        assertThat(connect(token(null)).awaitError()).contains("expired or is not valid");
        assertThat(connect(token("not-a-uuid")).awaitError()).contains("expired or is not valid");
    }

    @Test
    void closesTheRejectedConnection() throws Exception {
        TestConnection connection = connect(null);
        connection.awaitError();

        assertThat(connection.closed.get(5, TimeUnit.SECONDS)).isNotNull();
    }

    @Test
    void closesTheConnectionWhenTheTokenExpires() throws Exception {
        TestConnection connection = connect(token(UUID.randomUUID(), Instant.now().plusSeconds(2)));
        assertThat(connection.session().isConnected()).isTrue();

        assertThat(connection.closed.get(10, TimeUnit.SECONDS)).isNotNull();
    }
}
