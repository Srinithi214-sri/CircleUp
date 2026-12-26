package com.example.service;

import com.example.dto.AuthTokenResponse;
import com.example.exception.InvalidRefreshTokenException;
import com.example.model.RefreshToken;
import com.example.model.Role;
import com.example.model.User;
import com.example.model.UserStatus;
import com.example.repository.RefreshTokenRepository;
import com.example.repository.UserRepository;
import com.example.security.CustomerUserDetails;
import com.example.security.JwtUtil;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.security.KeyPairGenerator;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class RefreshTokenServiceTest {

    private Map<UUID, User> users;
    private Map<UUID, RefreshToken> tokens;
    private PublicKey publicKey;
    private RefreshTokenService service;
    private Instant now;
    private User activeUser;

    @BeforeEach
    void setUp() throws Exception {
        users = new HashMap<>();
        tokens = new HashMap<>();
        now = Instant.parse("2026-12-25T10:00:00Z");

        activeUser = new User();
        activeUser.setId(UUID.randomUUID());
        activeUser.setFullName("Alice Member");
        activeUser.setEmail("alice@example.com");
        activeUser.setPassword("encoded");
        activeUser.setDateOfBirth(LocalDate.of(1995, 5, 10));
        activeUser.setRegion("North");
        activeUser.setRole(Role.MEMBER);
        activeUser.setStatus(UserStatus.ACTIVE);
        users.put(activeUser.getId(), activeUser);

        RefreshTokenRepository refreshTokenRepository = (RefreshTokenRepository) Proxy.newProxyInstance(
                RefreshTokenRepository.class.getClassLoader(),
                new Class<?>[]{RefreshTokenRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "save" -> {
                        RefreshToken rt = (RefreshToken) args[0];
                        if (rt.getId() == null) {
                            rt.setId(UUID.randomUUID());
                        }
                        tokens.put(rt.getId(), rt);
                        yield rt;
                    }
                    case "findByTokenHash" -> tokens.values().stream()
                            .filter(rt -> rt.getTokenHash().equals(args[0]))
                            .findFirst();
                    case "markRevokedIfActive" -> {
                        UUID id = (UUID) args[0];
                        Instant at = (Instant) args[1];
                        RefreshToken rt = tokens.get(id);
                        if (rt != null && !rt.isRevoked() && rt.getExpiresAt().isAfter(at)) {
                            rt.setRevoked(true);
                            rt.setRevokedAt(at);
                            yield 1;
                        }
                        yield 0;
                    }
                    case "toString" -> "In-memory RefreshTokenRepository";
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        UserRepository userRepository = (UserRepository) Proxy.newProxyInstance(
                UserRepository.class.getClassLoader(),
                new Class<?>[]{UserRepository.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "findById" -> Optional.ofNullable(users.get(args[0]));
                    case "toString" -> "In-memory UserRepository";
                    default -> throw new UnsupportedOperationException(method.getName());
                });

        KeyPairGenerator keyPairGenerator = KeyPairGenerator.getInstance("RSA");
        keyPairGenerator.initialize(2048);
        var keyPair = keyPairGenerator.generateKeyPair();
        publicKey = keyPair.getPublic();
        JwtUtil jwtUtil = new JwtUtil();
        setField(jwtUtil, "privateKey", keyPair.getPrivate());
        setField(jwtUtil, "publicKey", publicKey);
        setField(jwtUtil, "expiration", 900_000L);

        service = new RefreshTokenService();
        setField(service, "refreshTokenRepository", refreshTokenRepository);
        setField(service, "userRepository", userRepository);
        setField(service, "jwtUtil", jwtUtil);
        setField(service, "refreshExpirationMillis", 604_800_000L);
        setField(service, "clock", Clock.fixed(now, ZoneOffset.UTC));
    }

    @Test
    void issuesTokenPairAndStoresOnlyHash() {
        AuthTokenResponse pair = service.issueTokenPair(new CustomerUserDetails(activeUser));

        assertNotNull(pair.accessToken());
        assertNotNull(pair.refreshToken());
        assertEquals("Bearer", pair.tokenType());
        assertEquals(900L, pair.expiresIn());
        assertEquals(1, tokens.size());

        RefreshToken stored = tokens.values().iterator().next();
        assertNotEquals(pair.refreshToken(), stored.getTokenHash());
        assertEquals(RefreshTokenService.hashToken(pair.refreshToken()), stored.getTokenHash());
        assertEquals(activeUser.getId(), stored.getUserId());
        assertEquals(now.plusMillis(604_800_000L), stored.getExpiresAt());
        assertFalse(stored.isRevoked());

        var claims = io.jsonwebtoken.Jwts.parser()
                .verifyWith(publicKey)
                .build()
                .parseSignedClaims(pair.accessToken())
                .getPayload();
        assertEquals("alice@example.com", claims.getSubject());
        assertEquals(activeUser.getId().toString(), claims.get("userId", String.class));
        assertEquals("Alice Member", claims.get("name", String.class));
    }

    @Test
    void refreshRotatesTokenAndPreventsReuse() {
        AuthTokenResponse first = service.issueTokenPair(new CustomerUserDetails(activeUser));

        AuthTokenResponse second = service.refresh(first.refreshToken());

        assertNotEquals(first.refreshToken(), second.refreshToken());
        assertNotNull(second.accessToken());
        assertEquals(2, tokens.size());
        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh(first.refreshToken()));

        AuthTokenResponse third = service.refresh(second.refreshToken());
        assertNotEquals(second.refreshToken(), third.refreshToken());
    }

    @Test
    void rejectsExpiredRefreshToken() throws Exception {
        AuthTokenResponse pair = service.issueTokenPair(new CustomerUserDetails(activeUser));
        setField(service, "clock", Clock.fixed(now.plusMillis(604_800_001L), ZoneOffset.UTC));

        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh(pair.refreshToken()));
    }

    @Test
    void logoutRevokesRefreshToken() {
        AuthTokenResponse pair = service.issueTokenPair(new CustomerUserDetails(activeUser));

        service.logout(pair.refreshToken());

        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh(pair.refreshToken()));
    }

    @Test
    void suspendedOrDeletedUserCannotRefresh() {
        AuthTokenResponse suspendedPair = service.issueTokenPair(new CustomerUserDetails(activeUser));
        activeUser.setStatus(UserStatus.SUSPENDED);
        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh(suspendedPair.refreshToken()));

        activeUser.setStatus(UserStatus.ACTIVE);
        AuthTokenResponse softDeletedPair = service.issueTokenPair(new CustomerUserDetails(activeUser));
        activeUser.setStatus(UserStatus.DELETED);
        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh(softDeletedPair.refreshToken()));

        activeUser.setStatus(UserStatus.ACTIVE);
        AuthTokenResponse hardDeletedPair = service.issueTokenPair(new CustomerUserDetails(activeUser));
        users.remove(activeUser.getId());
        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh(hardDeletedPair.refreshToken()));
    }

    @Test
    void rejectsUnknownOrBlankRefreshToken() {
        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh("unknown-token"));
        assertThrows(InvalidRefreshTokenException.class, () -> service.refresh("   "));
    }

    private static void setField(Object target, String name, Object value) throws Exception {
        Field field = target.getClass().getDeclaredField(name);
        field.setAccessible(true);
        field.set(target, value);
    }
}
