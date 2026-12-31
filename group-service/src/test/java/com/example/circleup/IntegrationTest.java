package com.example.circleup;

import static org.mockito.Mockito.clearInvocations;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import org.junit.jupiter.api.BeforeEach;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import org.testcontainers.postgresql.PostgreSQLContainer;

import com.example.circleup.events.EventBus;
import com.example.circleup.events.OutboxRelay;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

//Starts the whole app on a throwaway PostgreSQL (needs Docker), with a throwaway key pair to sign tokens
//the same way authentication-service does
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
abstract class IntegrationTest {

	private static final KeyPair KEYS = newKeyPair();

	//One database for all test classes; Testcontainers removes it when the tests are done
	private static final PostgreSQLContainer POSTGRES = new PostgreSQLContainer("postgres:17-alpine");

	static {
		POSTGRES.start();
	}

	@Autowired
	protected MockMvc mockMvc;

	//A fake in place of the real one, so the tests need no Valkey and can check what would be published
	@MockitoBean
	protected EventBus eventBus;

	@Autowired
	protected OutboxRelay outboxRelay;

	//Messages left waiting by another test are not this test's business
	@BeforeEach
	void emptyOutbox() {
		outboxRelay.sendWaiting();
		clearInvocations(eventBus);
	}

	//The tests send the waiting messages themselves (application-test.properties turns the timer off),
	//so what reached the event bus never depends on timing
	protected EventBus sentEvents() {
		outboxRelay.sendWaiting();
		return eventBus;
	}

	@DynamicPropertySource
	static void publicKey(DynamicPropertyRegistry registry) throws Exception {
		Path file = Files.createTempFile("jwt-public", ".pem");
		file.toFile().deleteOnExit();
		Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
				+ Base64.getMimeEncoder().encodeToString(KEYS.getPublic().getEncoded())
				+ "\n-----END PUBLIC KEY-----\n");
		registry.add("JWT_PUBLIC_KEY_PATH", file::toString);
		registry.add("spring.datasource.url", POSTGRES::getJdbcUrl);
		registry.add("spring.datasource.username", POSTGRES::getUsername);
		registry.add("spring.datasource.password", POSTGRES::getPassword);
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

	//The name each test user has in their token
	static String nameOf(Object userId) {
		return "User " + userId;
	}

	static String token(Object userId) {
		return token(userId, Instant.now().plusSeconds(60), KEYS.getPrivate());
	}

	static String token(Object userId, Instant expiresAt) {
		return token(userId, expiresAt, KEYS.getPrivate());
	}

	static String token(Object userId, Instant expiresAt, PrivateKey key) {
		return token(userId, "member@example.com", expiresAt, key);
	}

	//A token whose subject (the account's email, as authentication-service makes it) is the given address
	static String tokenWithEmail(Object userId, String email) {
		return token(userId, email, Instant.now().plusSeconds(60), KEYS.getPrivate());
	}

	private static String token(Object userId, String email, Instant expiresAt, PrivateKey key) {
		try {
			JWTClaimsSet claims = new JWTClaimsSet.Builder()
					.subject(email)
					.claim("role", "MEMBER")
					.claim("userId", userId == null ? null : userId.toString())
					.claim("name", nameOf(userId))
					.expirationTime(Date.from(expiresAt))
					.build();
			SignedJWT jwt = new SignedJWT(new JWSHeader(JWSAlgorithm.RS256), claims);
			jwt.sign(new RSASSASigner(key));
			return jwt.serialize();
		} catch (Exception e) {
			throw new IllegalStateException(e);
		}
	}
}
