package ru.simplepay.auth.service;

import io.jsonwebtoken.Jwts;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import ru.simplepay.common.security.JwtPem;

import java.security.PrivateKey;
import java.time.Duration;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

/**
 * Issues JWTs signed with an RSA private key (RS256).
 *
 * Asymmetric on purpose. With the old shared HMAC secret, {@code ledger-service}
 * could verify tokens and also mint them, so any compromise of the service that
 * touches money was also a compromise of authentication. Now the ledger holds
 * only the public half: it can check a signature and nothing else.
 *
 * The algorithm is named explicitly rather than inferred from the key. Under the
 * HMAC scheme it was derived from the key length, which worked but meant the
 * algorithm was a side effect of a config string's size - see the note in
 * JwtAuthTest.
 */
@Service
public class JwtService {

    private final PrivateKey key;
    private final Duration ttl;

    public JwtService(
            @Value("${simplepay.jwt.private-key}") String privateKeyPem,
            @Value("${simplepay.jwt.ttl-minutes:60}") long ttlMinutes) {
        this.key = JwtPem.readPrivateKey(privateKeyPem);
        this.ttl = Duration.ofMinutes(ttlMinutes);
    }

    public String issueToken(UUID userId, String username) {
        Instant now = Instant.now();
        return Jwts.builder()
                .subject(username)
                .claim("uid", userId.toString())
                .issuedAt(Date.from(now))
                .expiration(Date.from(now.plus(ttl)))
                .signWith(key, Jwts.SIG.RS256)
                .compact();
    }

    public long getTtlSeconds() {
        return ttl.toSeconds();
    }
}
