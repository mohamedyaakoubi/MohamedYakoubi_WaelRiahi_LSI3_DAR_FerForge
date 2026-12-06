package tn.fss.ferforge.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Threat model T100: a bot's code can come from a mounted file, and no error message shows it. */
class EnrollCodeTest {

    private static final String CODE = "ABCD-EFGH-JKMN-PQRS-TVWX-YZ23";

    @TempDir
    Path dir;

    @Test
    void readsTheCodeFromTheVariable() throws Exception {
        assertEquals(CODE, EnrollCode.from(Map.of("FERFORGE_ENROLL_CODE", " " + CODE + " ")));
    }

    @Test
    void readsTheCodeFromAFileWithoutItsLineEnd() throws Exception {
        Path file = dir.resolve("code");
        Files.writeString(file, CODE + "\r\n", StandardCharsets.UTF_8);
        assertEquals(CODE, EnrollCode.from(Map.of("FERFORGE_ENROLL_CODE_FILE", file.toString())));
    }

    @Test
    void refusesWhenNoCodeIsGiven() {
        EnrollCode.Missing missing = assertThrows(EnrollCode.Missing.class, () -> EnrollCode.from(Map.of()));
        assertFalse(missing.getMessage().isBlank());
    }

    @Test
    void refusesAnEmptyFile() throws Exception {
        Path file = dir.resolve("code");
        Files.writeString(file, "\n", StandardCharsets.UTF_8);
        assertThrows(EnrollCode.Missing.class, () -> EnrollCode.from(Map.of("FERFORGE_ENROLL_CODE_FILE", file.toString())));
    }

    @Test
    void refusesAMissingFileWithoutGuessing() {
        assertThrows(EnrollCode.Missing.class,
                () -> EnrollCode.from(Map.of("FERFORGE_ENROLL_CODE_FILE", dir.resolve("absent").toString())));
    }

    @Test
    void refusesBothWaysAtOnceAndNeverShowsTheCode() throws Exception {
        Path file = dir.resolve("code");
        Files.writeString(file, CODE, StandardCharsets.UTF_8);
        EnrollCode.Missing both = assertThrows(EnrollCode.Missing.class, () -> EnrollCode.from(
                Map.of("FERFORGE_ENROLL_CODE", CODE, "FERFORGE_ENROLL_CODE_FILE", file.toString())));
        assertFalse(both.getMessage().contains(CODE));
        assertFalse(both.getMessage().contains("ABCD"));
    }

    @Test
    void refusesAFileTooLargeToBeACode() throws Exception {
        Path file = dir.resolve("code");
        Files.writeString(file, "A".repeat(1000), StandardCharsets.UTF_8);
        assertThrows(EnrollCode.Missing.class, () -> EnrollCode.from(Map.of("FERFORGE_ENROLL_CODE_FILE", file.toString())));
    }
}
