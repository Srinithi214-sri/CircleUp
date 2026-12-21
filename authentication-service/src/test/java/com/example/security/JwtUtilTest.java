package com.example.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;

import java.lang.reflect.Field;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Date;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class JwtUtilTest {

    private PrivateKey privateKey;
    private PublicKey publicKey;
    private JwtUtil jwtUtil;

    @BeforeEach
    void setUp() throws Exception {
        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        KeyPair keyPair = keyPairGenerator.generateKeyPair();
        privateKey = keyPair.getPrivate();
        publicKey = keyPair.getPublic();

        jwtUtil = new JwtUtil();
        setField(jwtUtil, "privateKey", privateKey);
        setField(jwtUtil, "publicKey", publicKey);
        setField(jwtUtil, "expiration", 60_000L);
    }

    @Test
    void generatesSignedTokenWithSubjectRoleIssuedAtAndExpiration() {
        UserDetails userDetails = User.withUsername("member@example.com")
                .password("encoded-password")
                .authorities(new SimpleGrantedAuthority("ROLE_MEMBER"))
                .build();
        Date beforeGeneration = new Date();

        String token = jwtUtil.generateToken(userDetails);

        Claims claims = Jwts.parser()
                .verifyWith(publicKey)
                .build()
                .parseSignedClaims(token)
                .getPayload();
        Date afterGeneration = new Date();

        assertEquals("member@example.com", claims.getSubject());
        assertEquals("MEMBER", claims.get("role", String.class));
        assertNotNull(claims.getIssuedAt());
        assertNotNull(claims.getExpiration());
        assertFalse(claims.getIssuedAt().before(
                new Date(beforeGeneration.getTime() - 1000)
        ));
        assertFalse(claims.getIssuedAt().after(afterGeneration));
        assertTrue(claims.getExpiration().after(claims.getIssuedAt()));
        assertTrue(claims.getExpiration().getTime() - claims.getIssuedAt().getTime() >= 59_000L);
    }

    @Test
    void tokenContainsTheUserIdAndNameForOtherServices() {
        com.example.model.User user = new com.example.model.User();
        user.setId(java.util.UUID.randomUUID());
        user.setEmail("member@example.com");
        user.setFullName("Test Member");

        String token = jwtUtil.generateToken(new CustomerUserDetails(user));

        Claims claims = Jwts.parser().verifyWith(publicKey).build().parseSignedClaims(token).getPayload();
        assertEquals(user.getId().toString(), claims.get("userId", String.class));
        assertEquals("Test Member", claims.get("name", String.class));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = JwtUtil.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
