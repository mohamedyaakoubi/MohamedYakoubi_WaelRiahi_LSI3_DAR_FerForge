package tn.fss.ferforge.bot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;

/**
 * Where a bot finds its one-time enrollment code (threat model T100): either the variable
 * {@code FERFORGE_ENROLL_CODE}, or a file named by {@code FERFORGE_ENROLL_CODE_FILE}. The file is the
 * way used for containers, because a variable shows in {@code docker inspect}. Never both at once, and
 * no message ever contains the code.
 */
final class EnrollCode {

    /** Longer than any code the server makes (24 letters and 5 dashes), with room for spaces. */
    private static final int MAX_BYTES = 128;

    /** No usable code was given; the message says what to set, never a code. */
    static final class Missing extends Exception {
        Missing(String message) {
            super(message);
        }
    }

    private EnrollCode() {}

    static String from(Map<String, String> env) throws Missing {
        String inline = env.getOrDefault("FERFORGE_ENROLL_CODE", "").trim();
        String fileName = env.getOrDefault("FERFORGE_ENROLL_CODE_FILE", "").trim();
        if (!inline.isEmpty() && !fileName.isEmpty()) {
            throw new Missing("Set FERFORGE_ENROLL_CODE or FERFORGE_ENROLL_CODE_FILE, not both.");
        }
        String code = fileName.isEmpty() ? inline : read(Path.of(fileName));
        if (code.isEmpty()) {
            throw new Missing("Set FERFORGE_ENROLL_CODE_FILE to a file holding a judge's one-time enrollment code"
                    + " (or FERFORGE_ENROLL_CODE to the code).");
        }
        return code;
    }

    private static String read(Path file) throws Missing {
        try {
            if (Files.size(file) > MAX_BYTES) {
                throw new Missing("The enrollment code file is too large to hold one code.");
            }
            return Files.readString(file, StandardCharsets.UTF_8).trim();
        } catch (IOException e) {
            throw new Missing("The enrollment code file cannot be read.");
        }
    }
}
