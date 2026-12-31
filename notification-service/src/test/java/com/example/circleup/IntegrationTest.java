package com.example.circleup;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

import com.example.circleup.realtime.delivery.RealtimeEventPublisher;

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

	@Autowired
	protected MockMvc mockMvc;

	//A fake, so the tests never write to a real Valkey (one may be running on this machine).
	//realtime/LiveNotificationTest checks that a real published entry reaches the browser.
	@MockitoBean
	protected RealtimeEventPublisher realtimeEvents;

	@DynamicPropertySource
	static void publicKey(DynamicPropertyRegistry registry) throws Exception {
		Path file = Files.createTempFile("jwt-public", ".pem");
		file.toFile().deleteOnExit();
		Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
				+ Base64.getMimeEncoder().encodeToString(KEYS.getPublic().getEncoded())
				+ "\n-----END PUBLIC KEY-----\n");
		registry.add("JWT_PUBLIC_KEY_PATH", file::toString);
		TestContainers.useDatabase(registry);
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
		return token(userId, Instant.now().plusSeconds(60), KEYS.getPrivate());
	}

	static String token(Object userId, Instant expiresAt) {
		return token(userId, expiresAt, KEYS.getPrivate());
	}

	static String token(Object userId, Instant expiresAt, PrivateKey key) {
		try {
			JWTClaimsSet claims = new JWTClaimsSet.Builder()
					.subject("member@example.com")
					.claim("role", "MEMBER")
					.claim("userId", userId == null ? null : userId.toString())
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
