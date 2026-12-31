package com.example.service;

import com.example.dto.AuthTokenResponse;
import com.example.exception.InvalidRefreshTokenException;
import com.example.model.RefreshToken;
import com.example.model.User;
import com.example.model.UserStatus;
import com.example.repository.RefreshTokenRepository;
import com.example.repository.UserRepository;
import com.example.security.CustomerUserDetails;
import com.example.security.JwtUtil;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Clock;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.UUID;

@Service
public class RefreshTokenService {

    private static final int TOKEN_BYTE_LENGTH = 32;
    private static final SecureRandom SECURE_RANDOM = new SecureRandom();
    private static final String INVALID_TOKEN_MESSAGE = "Invalid or expired refresh token";

    @Autowired
    private RefreshTokenRepository refreshTokenRepository;

    @Autowired
    private UserRepository userRepository;

    @Autowired
    private JwtUtil jwtUtil;

    @Value("${jwt.refresh-expiration:604800000}")
    private long refreshExpirationMillis;

    private Clock clock = Clock.systemUTC();

    @Transactional
    public AuthTokenResponse issueTokenPair(CustomerUserDetails userDetails) {
        UUID userId = userDetails.getId();
        String accessToken = jwtUtil.generateToken(userDetails);
        String rawRefreshToken = createAndStoreRefreshToken(userId);
        return new AuthTokenResponse(accessToken, rawRefreshToken, "Bearer", jwtUtil.getExpirationSeconds());
    }

    @Transactional(noRollbackFor = InvalidRefreshTokenException.class)
    public AuthTokenResponse refresh(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            throw new InvalidRefreshTokenException(INVALID_TOKEN_MESSAGE);
        }

        Instant now = clock.instant();
        String hash = hashToken(rawRefreshToken);

        RefreshToken stored = refreshTokenRepository.findByTokenHash(hash)
                .orElseThrow(() -> new InvalidRefreshTokenException(INVALID_TOKEN_MESSAGE));

        if (stored.isRevoked() || !stored.getExpiresAt().isAfter(now)) {
            throw new InvalidRefreshTokenException(INVALID_TOKEN_MESSAGE);
        }

        int revoked = refreshTokenRepository.markRevokedIfActive(stored.getId(), now);
        if (revoked != 1) {
            throw new InvalidRefreshTokenException(INVALID_TOKEN_MESSAGE);
        }

        User user = userRepository.findById(stored.getUserId())
                .orElseThrow(() -> new InvalidRefreshTokenException(INVALID_TOKEN_MESSAGE));
        if (user.getStatus() != UserStatus.ACTIVE) {
            throw new InvalidRefreshTokenException("Account is not active");
        }

        return issueTokenPair(new CustomerUserDetails(user));
    }

    @Transactional
    public void logout(String rawRefreshToken) {
        if (rawRefreshToken == null || rawRefreshToken.isBlank()) {
            return;
        }
        Instant now = clock.instant();
        refreshTokenRepository.findByTokenHash(hashToken(rawRefreshToken))
                .ifPresent(token -> refreshTokenRepository.markRevokedIfActive(token.getId(), now));
    }

    public static String hashToken(String rawToken) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(rawToken.getBytes(StandardCharsets.UTF_8));
            return HexFormat.of().formatHex(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IllegalStateException("SHA-256 is not available", exception);
        }
    }

    private String createAndStoreRefreshToken(UUID userId) {
        byte[] bytes = new byte[TOKEN_BYTE_LENGTH];
        SECURE_RANDOM.nextBytes(bytes);
        String rawToken = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);

        Instant now = clock.instant();
        RefreshToken refreshToken = new RefreshToken();
        refreshToken.setUserId(userId);
        refreshToken.setTokenHash(hashToken(rawToken));
        refreshToken.setCreatedAt(now);
        refreshToken.setExpiresAt(now.plusMillis(refreshExpirationMillis));
        refreshToken.setRevoked(false);
        refreshTokenRepository.save(refreshToken);

        return rawToken;
    }
}
