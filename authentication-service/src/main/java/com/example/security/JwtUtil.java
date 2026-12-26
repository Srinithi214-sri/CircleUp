package com.example.security;
import org.springframework.security.core.GrantedAuthority;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.stereotype.Component;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Date;

@Component
public class JwtUtil {
    @Autowired
    private PrivateKey privateKey;

    @Autowired
    private PublicKey publicKey;

    @Value("${jwt.expiration}")
    private long expiration;

    public long getExpirationSeconds() {
        return expiration / 1000L;
    }


    public String generateToken(UserDetails userDetails) {
                JwtBuilder token = Jwts.builder()
                .subject(userDetails.getUsername())
                .claim("role", userDetails.getAuthorities().stream()
                        .findFirst()
                        .map(GrantedAuthority::getAuthority)
                        .map(role -> role.replaceFirst("^ROLE_", ""))
                        .orElse("MEMBER"))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(privateKey, Jwts.SIG.RS256);

        // The other services use this id to know who is making the request,
        // and the name to show them to other people.
        if (userDetails instanceof CustomerUserDetails customerUserDetails) {
            token.claim("userId", customerUserDetails.getId().toString());
            token.claim("name", customerUserDetails.getFullName());
        }

        return token.signWith(privateKey, Jwts.SIG.RS256).compact();
    }
}
