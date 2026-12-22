package com.circleup.expense_service.security;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.GeneralSecurityException;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.UUID;
import java.util.function.Consumer;

import org.springframework.test.context.DynamicPropertyRegistry;

import com.nimbusds.jose.JOSEException;
import com.nimbusds.jose.JWSAlgorithm;
import com.nimbusds.jose.JWSHeader;
import com.nimbusds.jose.JWSSigner;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.RSASSASigner;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;

/**
 * Test-only RSA key pair and tokens shaped like the ones authentication-service issues
 * (RS256, sub = email, role, userId, iat, exp). Keys are generated per test run and
 * never written anywhere except the public key to a temp file.
 */
public final class TestJwt {

    public static final UUID USER_ID = UUID.fromString("3f2b8c1e-4d5a-4e6f-9a7b-1c2d3e4f5a6b");
    public static final String EMAIL = "member@example.com";
    public static final String ROLE = "MEMBER";
    public static final String NAME = "Asha";

    public static final KeyPair KEYS = newKeyPair();
    /** A different key pair, for invalid-signature tests. */
    public static final KeyPair OTHER_KEYS = newKeyPair();

    private static final Path PUBLIC_KEY_FILE = writePublicKey();

    private TestJwt() {
    }

    /** Points spring.security.oauth2.resourceserver.jwt.public-key-location at the test public key. */
    public static void registerPublicKey(DynamicPropertyRegistry registry) {
        registry.add("JWT_PUBLIC_KEY_PATH", PUBLIC_KEY_FILE::toString);
    }

    public static String bearer(String token) {
        return "Bearer " + token;
    }

    /** A valid token for {@link #USER_ID}, expiring in one hour. */
    public static String validToken() {
        return token(claims -> { });
    }

    /** A valid token, then adjusted by the caller (remove or replace claims). */
    public static String token(Consumer<JWTClaimsSet.Builder> customizer) {
        return sign(JWSAlgorithm.RS256, new RSASSASigner(KEYS.getPrivate()), customizer);
    }

    public static String tokenSignedWith(PrivateKey key) {
        return sign(JWSAlgorithm.RS256, new RSASSASigner(key), claims -> { });
    }

    /** Signed with HMAC-SHA256 instead of RS256. */
    public static String hs256Token() {
        try {
            byte[] secret = new byte[32];
            new java.security.SecureRandom().nextBytes(secret);
            return sign(JWSAlgorithm.HS256, new MACSigner(secret), claims -> { });
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String sign(
            JWSAlgorithm algorithm, JWSSigner signer, Consumer<JWTClaimsSet.Builder> customizer) {

        Instant now = Instant.now();
        JWTClaimsSet.Builder claims = new JWTClaimsSet.Builder()
                .subject(EMAIL)
                .claim("role", ROLE)
                .claim("userId", USER_ID.toString())
                .claim("name", NAME)
                .issueTime(Date.from(now))
                .expirationTime(Date.from(now.plusSeconds(3600)));
        customizer.accept(claims);

        try {
            SignedJWT jwt = new SignedJWT(new JWSHeader(algorithm), claims.build());
            jwt.sign(signer);
            return jwt.serialize();
        } catch (JOSEException e) {
            throw new IllegalStateException(e);
        }
    }

    private static KeyPair newKeyPair() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Path writePublicKey() {
        try {
            Path file = Files.createTempFile("expense-service-test-jwt-public", ".pem");
            file.toFile().deleteOnExit();
            Files.writeString(file, "-----BEGIN PUBLIC KEY-----\n"
                    + Base64.getMimeEncoder(64, "\n".getBytes()).encodeToString(KEYS.getPublic().getEncoded())
                    + "\n-----END PUBLIC KEY-----\n");
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }
}
