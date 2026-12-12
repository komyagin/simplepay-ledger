package ru.simplepay.ledger;

import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.PrivateKey;
import java.security.PublicKey;
import java.util.Base64;

/**
 * A throwaway RSA keypair for the test suite, generated at runtime.
 *
 * Generated rather than committed so that no private key - not even a fake one -
 * ever appears in the repository or in a gitleaks baseline. A checked-in test key
 * trains reviewers and scanners to wave PEM blocks through, and the one that
 * matters is the one they should be stopping.
 */
public final class TestKeys {

    private static final KeyPair SERVER = generate();
    private static final KeyPair FOREIGN = generate();

    private TestKeys() {
    }

    public static PrivateKey privateKey() {
        return SERVER.getPrivate();
    }

    /** The public half matching {@link #privateKey()}, i.e. the one the app loads. */
    public static PublicKey publicKey() {
        return SERVER.getPublic();
    }

    public static String privatePem() {
        return toPem("PRIVATE KEY", SERVER.getPrivate().getEncoded());
    }

    public static String publicPem() {
        return toPem("PUBLIC KEY", SERVER.getPublic().getEncoded());
    }

    /**
     * A keypair with no relationship to the server's. Used for "signed by someone
     * else", which is the case that passes when verification is really just parsing.
     */
    public static KeyPair foreign() {
        return FOREIGN;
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

    private static String toPem(String label, byte[] der) {
        String body = Base64.getMimeEncoder(64, "\n".getBytes(StandardCharsets.US_ASCII))
                .encodeToString(der);
        return "-----BEGIN " + label + "-----\n" + body + "\n-----END " + label + "-----\n";
    }
}
