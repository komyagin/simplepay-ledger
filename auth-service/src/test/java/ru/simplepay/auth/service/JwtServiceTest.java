package ru.simplepay.auth.service;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.ExpiredJwtException;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * JwtService at its own level.
 *
 * Until now token behaviour was only observed through the ledger's filter, which
 * proves what the boundary accepts but not what the issuer guarantees - and the two
 * are different questions when the issuer is the only party that can create a
 * forgery. These tests parse the tokens back, so expiry and claims are checked as
 * produced rather than as survived.
 *
 * The keypair is generated per run: nothing here commits a private key, not even a
 * throwaway one.
 */
class JwtServiceTest {

    private static final KeyPair SERVER = generate();
    private static final KeyPair FOREIGN = generate();

    private final JwtService service =
            new JwtService(pem("PRIVATE KEY", SERVER.getPrivate().getEncoded()), 60);

    @Test
    void aTokenCarriesTheSubjectAndUserIdItWasGiven() {
        UUID userId = UUID.randomUUID();
        String token = service.issueToken(userId, "anna");

        var claims = parse(token, SERVER);

        assertThat(claims.getSubject()).isEqualTo("anna");
        assertThat(claims.get("uid", String.class)).isEqualTo(userId.toString());
    }

    @Test
    void theSignatureIsAsymmetricAndNamed() {
        String token = service.issueToken(UUID.randomUUID(), "anna");

        String header = new String(
                Base64.getUrlDecoder().decode(token.split("\\.")[0]), StandardCharsets.UTF_8);
        assertThat(header).contains("RS256");

        // Anyone holding the public half can verify...
        assertThatCode(() -> parse(token, SERVER)).doesNotThrowAnyException();
        // ...and nobody else can produce one.
        assertThatThrownBy(() -> parse(token, FOREIGN))
                .isInstanceOf(JwtException.class);
    }

    @Test
    void aTokenIssuedWithZeroTtlIsAlreadyExpired() {
        // Expiry was previously only exercised by the ledger tests, which mint
        // their own tokens; this pins that the issuer actually sets an expiration
        // and that the value it sets is honoured on parse.
        JwtService instant =
                new JwtService(pem("PRIVATE KEY", SERVER.getPrivate().getEncoded()), 0);

        String token = instant.issueToken(UUID.randomUUID(), "anna");

        assertThatThrownBy(() -> parse(token, SERVER))
                .isInstanceOf(ExpiredJwtException.class);
    }

    @Test
    void theAdvertisedTtlMatchesTheConfiguredOne() {
        assertThat(service.getTtlSeconds()).isEqualTo(60 * 60);
    }

    private static Claims parse(String token, KeyPair verifier) {
        return Jwts.parser()
                .verifyWith(verifier.getPublic())
                .build()
                .parseSignedClaims(token)
                .getPayload();
    }

    private static KeyPair generate() {
        try {
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            return generator.generateKeyPair();
        } catch (Exception e) {
            throw new IllegalStateException(e);
        }
    }

    private static String pem(String label, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(der);
        return "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n";
    }
}
