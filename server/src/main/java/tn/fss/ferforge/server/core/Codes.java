package tn.fss.ferforge.server.core;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import tn.fss.ferforge.common.crypto.Fingerprints;

/**
 * One-time enrollment codes (threat model T23): how they are made, and the only form the server
 * keeps, their SHA-256 fingerprint. With at least 112 bits, a plain fingerprint is enough
 * (ASVS v5.0.0-6.5.2); a slow password hash is only required below that.
 */
public final class Codes {

    /** No 0/O, 1/I/L or U: easy to read aloud and to type. */
    public static final String ALPHABET = "ABCDEFGHJKMNPQRSTVWXYZ23456789";

    /** 24 characters from 30 letters: about 118 bits. */
    public static final int LENGTH = 24;

    private Codes() {}

    /** A code from a cryptographic random generator, in six groups of four (ASVS v5.0.0-6.5.3). */
    public static String newCode(SecureRandom random) {
        StringBuilder code = new StringBuilder();
        for (int i = 0; i < LENGTH; i++) {
            if (i > 0 && i % 4 == 0) {
                code.append('-');
            }
            code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        }
        return code.toString();
    }

    /** The fingerprint the server keeps: dashes, spaces and case do not matter. */
    public static String hash(String code) {
        String normalized = code.replace("-", "").replaceAll("\\s+", "").toUpperCase(Locale.ROOT);
        return Fingerprints.sha256Hex(normalized.getBytes(StandardCharsets.UTF_8));
    }

    /** Compares two fingerprints in constant time. */
    static boolean sameHash(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.US_ASCII), b.getBytes(StandardCharsets.US_ASCII));
    }
}
