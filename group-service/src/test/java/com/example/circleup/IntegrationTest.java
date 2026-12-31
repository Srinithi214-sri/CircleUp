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

import com.example.circleup.events.EventBus;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

//Starts the whole app on an in-memory database, with a throwaway key pair to sign tokens
//the same way authentication-service does
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
abstract class IntegrationTest {

	private static final KeyPair KEYS = newKeyPair();

	@Autowired
	protected MockMvc mockMvc;

	//A fake in place of the real one, so the tests need no Valkey and can check what would be published
	@MockitoBean
	protected EventBus eventBus;

	@DynamicPropertySource
	static void publicKey(DynamicPropertyRegistry registry) throws Exception {
		Path file = Files.createTempFile("jwt-public", ".pem");
		file.toFile().deleteOnExit();
		Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
				+ Base64.getMimeEncoder().encodeToString(KEYS.getPublic().getEncoded())
				+ "\n-----END PUBLIC KEY-----\n");
		registry.add("JWT_PUBLIC_KEY_PATH", file::toString);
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
