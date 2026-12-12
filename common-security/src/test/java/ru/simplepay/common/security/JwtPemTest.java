package ru.simplepay.common.security;

import org.junit.jupiter.api.Test;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.util.Base64;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * The parser both services depend on agreeing with each other.
 *
 * A Secret can deliver a key with or without armour, with CRLF line endings, or
 * as one long base64 run, and none of those announce themselves until a token
 * fails to verify in the one environment that used the odd form. So the tolerant
 * cases are pinned here, along with the refusal: an empty key must be an error at
 * startup rather than a service that boots and rejects everything.
 */
class JwtPemTest {

    private static final KeyPair PAIR = generate();

    @Test
    void anArmouredKeypairRoundTrips() {
        String privatePem = pem("PRIVATE KEY", PAIR.getPrivate().getEncoded());
        String publicPem = pem("PUBLIC KEY", PAIR.getPublic().getEncoded());

        assertThat(JwtPem.readPrivateKey(privatePem).getAlgorithm()).isEqualTo("RSA");
        assertThat(JwtPem.readPublicKey(publicPem).getAlgorithm()).isEqualTo("RSA");
        assertThat(JwtPem.readPrivateKey(privatePem).getEncoded())
                .isEqualTo(PAIR.getPrivate().getEncoded());
    }

    @Test
    void armourAndLineEndingsAreNotLoadBearing() {
        String bare = Base64.getEncoder().encodeToString(PAIR.getPublic().getEncoded());
        String crlf = pem("PUBLIC KEY", PAIR.getPublic().getEncoded()).replace("\n", "\r\n");
        String padded = "\n\n  " + pem("PUBLIC KEY", PAIR.getPublic().getEncoded()) + "  \n";

        assertThat(JwtPem.readPublicKey(bare).getEncoded())
                .isEqualTo(PAIR.getPublic().getEncoded());
        assertThat(JwtPem.readPublicKey(crlf).getEncoded())
                .isEqualTo(PAIR.getPublic().getEncoded());
        assertThat(JwtPem.readPublicKey(padded).getEncoded())
                .isEqualTo(PAIR.getPublic().getEncoded());
    }

    @Test
    void anEmptyKeyRefusesToStartRatherThanBootAndRejectEverything() {
        assertThatThrownBy(() -> JwtPem.readPublicKey("   "))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("empty");

        assertThatThrownBy(() -> JwtPem.readPrivateKey(null))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("empty");
    }

    @Test
    void garbageIsReportedAsAKeyProblemNotAnOpaqueCrash() {
        String notBase64 = "-----BEGIN PUBLIC KEY-----\nnot base64 at all !!!\n-----END PUBLIC KEY-----";

        assertThatThrownBy(() -> JwtPem.readPublicKey(notBase64))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("public key");
    }

    @Test
    void aPrivateKeySuppliedWhereAPublicKeyIsExpectedIsRejected() {
        // Easy to get backwards when editing a Secret, and the confusing part is
        // that both parse without error if the parser is permissive about the
        // key spec. Saying which half was expected is the whole fix.
        String privatePem = pem("PRIVATE KEY", PAIR.getPrivate().getEncoded());

        assertThatThrownBy(() -> JwtPem.readPublicKey(privatePem))
                .isInstanceOf(IllegalArgumentException.class)
                .hasMessageContaining("public key");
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
