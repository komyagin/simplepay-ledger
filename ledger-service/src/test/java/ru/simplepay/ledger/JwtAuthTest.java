package ru.simplepay.ledger;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

import javax.crypto.SecretKey;
import java.nio.charset.StandardCharsets;
import java.security.PrivateKey;
import java.time.Instant;
import java.util.Date;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * The token check at the ledger boundary.
 *
 * {@code JwtAuthFilter} turns any {@code JwtException} into "no authentication",
 * which is correct but invisible: an expired token, a foreign signature and a
 * malformed string all produce the same 403. These tests pin that each of those
 * really is a 403 rather than a 200, because the failure mode that matters is a
 * token being accepted, not being accepted with the wrong reason.
 *
 * The last two cases are the ones that only exist because the key is asymmetric.
 * A verifier holding a shared secret cannot tell "signed by the right party" from
 * "signed by whoever holds the secret", and a verifier holding a public key has
 * to refuse the classic confusion attack where the public key itself is used as an
 * HMAC secret. Both properties come from how the parser is configured, so both are
 * asserted here rather than trusted to the library's defaults.
 */
@AutoConfigureMockMvc
class JwtAuthTest extends LedgerIntegrationTest {

    @Autowired private MockMvc mvc;

    @Test
    void aValidTokenAuthenticatesAndReportsItsAlgorithm() throws Exception {
        String token = token(TestKeys.privateKey(), Instant.now().plusSeconds(600));

        mvc.perform(get("/api/accounts/my").header("Authorization", "Bearer " + token))
                .andExpect(status().isOk());

        // Decoding the header rather than trusting a comment: under the old HMAC
        // scheme the algorithm was implicit in the key length, and implicit things
        // drift. It is named explicitly now, which is only verifiable from outside.
        String header = new String(
                java.util.Base64.getUrlDecoder().decode(token.split("\\.")[0]),
                StandardCharsets.UTF_8);
        assertThat(header).contains("RS256");
    }

    @Test
    void anExpiredTokenIsRejected() throws Exception {
        String token = token(TestKeys.privateKey(), Instant.now().minusSeconds(60));

        mvc.perform(get("/api/accounts/my").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void aTokenSignedWithAnotherKeyPairIsRejected() throws Exception {
        // Same shape, same subject, right algorithm - and no relationship to the
        // server's key. This is the case that would pass if verification were
        // ever weakened to "parse it and see".
        String token = token(TestKeys.foreign().getPrivate(), Instant.now().plusSeconds(600));

        mvc.perform(get("/api/accounts/my").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void aTamperedPayloadIsRejected() throws Exception {
        String token = token(TestKeys.privateKey(), Instant.now().plusSeconds(600));
        String[] parts = token.split("\\.");
        // Re-encode the payload with a different subject and keep the old
        // signature: the body no longer matches what was signed.
        String forged = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
                ("{\"sub\":\"someone-else\",\"uid\":\"" + UUID.randomUUID()
                        + "\",\"iat\":" + Instant.now().getEpochSecond()
                        + ",\"exp\":" + Instant.now().plusSeconds(600).getEpochSecond() + "}")
                        .getBytes(StandardCharsets.UTF_8));

        mvc.perform(get("/api/accounts/my")
                        .header("Authorization", "Bearer " + parts[0] + "." + forged + "." + parts[2]))
                .andExpect(status().isForbidden());
    }

    @Test
    void thePublicKeyCannotBeUsedAsAnHmacSecret() throws Exception {
        // The algorithm-confusion attack: the public key is not secret, so an
        // attacker can read it, declare alg=HS256, and sign with it as a symmetric
        // key. A verifier that picks the algorithm from the token header accepts
        // this. Refusing it is a property of verifyWith(PublicKey), and it is the
        // single most important reason this filter must not be "simplified".
        SecretKey asHmac = Keys.hmacShaKeyFor(TestKeys.publicKey().getEncoded());
        String token = Jwts.builder()
                .subject("attacker")
                .claim("uid", UUID.randomUUID().toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(Instant.now().plusSeconds(600)))
                .signWith(asHmac, Jwts.SIG.HS256)
                .compact();

        mvc.perform(get("/api/accounts/my").header("Authorization", "Bearer " + token))
                .andExpect(status().isForbidden());
    }

    @Test
    void noTokenAtAllIsRejected() throws Exception {
        mvc.perform(get("/api/accounts/my")).andExpect(status().isForbidden());
    }

    private String token(PrivateKey key, Instant expiresAt) {
        return Jwts.builder()
                .subject("jwt-test-user")
                .claim("uid", UUID.randomUUID().toString())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(expiresAt))
                .signWith(key, Jwts.SIG.RS256)
                .compact();
    }
}
