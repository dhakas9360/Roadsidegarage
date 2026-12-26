package com.example.Garage.security;

import io.jsonwebtoken.*;
import io.jsonwebtoken.security.Keys;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.nio.charset.StandardCharsets;
import java.security.Key;
import java.util.Date;
import java.util.List;
import java.util.Set;

@Component
@Slf4j
public class JwtUtils {

    /** These used to be the built-in defaults. The repository is public, so they protect nothing. */
    private static final Set<String> PUBLIC_KEYS = Set.of(
            "ThisIsASecretKeyForJwtDontUseInProductionChangeMe123456", "SecretKeyForJWTsDontUseInProd");
    private static final int MIN_KEY_BYTES = 32; // HS256

    private final Key key;
    private final long jwtExpirationMs;

    /**
     * Whoever knows the key can log in as anyone, so there is no default: with a real database the app
     * refuses to start without a private JWT_SECRET. Only the throwaway in-memory database (local
     * development, tests) gets a random key, new on every start.
     */
    public JwtUtils(@Value("${jwt.secret:}") String secret,
                    @Value("${jwt.expirationMs:3600000}") long jwtExpirationMs,
                    @Value("${spring.datasource.url:}") String databaseUrl) {
        this.jwtExpirationMs = jwtExpirationMs;
        String value = secret == null ? "" : secret.trim();
        if (value.isEmpty() && databaseUrl.startsWith("jdbc:h2:mem:")) {
            this.key = Keys.secretKeyFor(SignatureAlgorithm.HS256);
            log.info("No JWT_SECRET: using a random login key for this run (in-memory database only)");
            return;
        }
        String problem = value.isEmpty() ? "is not set"
                : PUBLIC_KEYS.contains(value) ? "is the old example value, which is public"
                : value.getBytes(StandardCharsets.UTF_8).length < MIN_KEY_BYTES ? "is too short (at least " + MIN_KEY_BYTES + " characters)"
                : null;
        if (problem != null) {
            throw new IllegalStateException("JWT_SECRET " + problem + ". It signs every login, so the app won't start without a private one. "
                    + "Add a long random value as the JWT_SECRET environment variable (on Render: Environment) and deploy again.");
        }
        this.key = Keys.hmacShaKeyFor(value.getBytes(StandardCharsets.UTF_8));
    }

    public String generateJwtToken(String username, List<String> roles) {
        Date now = new Date();
        Date expiry = new Date(now.getTime() + jwtExpirationMs);

        return Jwts.builder()
                .setSubject(username)
                .claim("roles", roles)
                .setIssuedAt(now)
                .setExpiration(expiry)
                .signWith(key, SignatureAlgorithm.HS256)
                .compact();
    }

    public String getUsernameFromJwtToken(String token) {
        return Jwts.parserBuilder().setSigningKey(key).build()
                .parseClaimsJws(token).getBody().getSubject();
    }

    public boolean validateJwtToken(String authToken) {
        try {
            Jwts.parserBuilder().setSigningKey(key).build().parseClaimsJws(authToken);
            return true;
        } catch (JwtException e) {
            return false;
        }
    }
}
