package com.example.security;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtBuilder;
import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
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


    public String generateToken(UserDetails userDetails) {

        CustomUserDetails customUserDetails = (CustomUserDetails) userDetails;

        return Jwts.builder()
                .subject(userDetails.getUsername())
                .claim("userId", customUserDetails.getId().toString())
                .claim("role", userDetails.getAuthorities().stream()
                        .findFirst()
                        .orElseThrow()
                        .getAuthority()
                        .replaceFirst("^ROLE_", ""))
                .issuedAt(new Date())
                .expiration(new Date(System.currentTimeMillis() + expiration))
                .signWith(privateKey, Jwts.SIG.RS256)
                .compact();
    }
        // The other services use this id to know who is making the request,
        // and the name to show them to other people (for example in a group's member list)
        if (userDetails instanceof CustomerUserDetails customerUserDetails) {
            token.claim("userId", customerUserDetails.getId().toString());
            token.claim("name", customerUserDetails.getFullName());
        }
        return token.compact();
    }
}
