package se.orassh.jdbc;

import java.security.SecureRandom;

/** Random text for markers that a result must not be able to forge. */
final class Nonce {

    private static final SecureRandom RANDOM = new SecureRandom();

    private Nonce() {
    }

    /** Sixteen random hex digits. */
    static String next() {
        return String.format("%016x", RANDOM.nextLong());
    }
}
