package tn.fss.ferforge.server.offsite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * N3, N7: the off-site copy holds only encrypted lines. The database never sees a team, a mark, a
 * judge id or a word; a line changed or moved in the database is refused; the server can still tell
 * "already copied" from "changed"; a copy made before encryption is still read back.
 */
class OffsiteCryptoTest {

    private static byte[] key() {
        byte[] k = new byte[32];
        new SecureRandom().nextBytes(k);
        return k;
    }

    private final byte[] secret = key();
    private final OffsiteCrypto crypto = new OffsiteCrypto(secret, "video-demo");
    private static final String LINE = "{\"payload\":{\"judgeId\":\"rev-01\",\"teamId\":\"team-03\",\"marks\":{\"subject\":25}},\"type\":\"score\"}";
    private static final String WORDS = "{\"comments\":{\"subject\":\"Clear and well argued\"},\"scoreId\":\"s-1\",\"works\":\"The demo\"}";

    /** Whether the stored line, as text or as its decoded bytes, holds this piece of the plain line. */
    private static boolean holds(String stored, String piece) {
        if (stored.contains(piece)) {
            return true;
        }
        String raw = new String(Base64.getDecoder().decode(stored.substring(OffsiteCrypto.PREFIX.length())),
                java.nio.charset.StandardCharsets.ISO_8859_1);
        return raw.contains(piece);
    }

    @Test
    void aLineGoesOutUnreadableAndComesBackWhole() {
        String sealed = crypto.record(7, LINE);
        assertTrue(sealed.startsWith(OffsiteCrypto.PREFIX));
        // the stored text is Base64 of random-looking bytes, which can hold any short run of letters or
        // digits by chance; so the check looks inside the decoded bytes for whole pieces of the line
        for (String secretPart : List.of("\"judgeId\":\"rev-01\"", "\"teamId\":\"team-03\"", "\"marks\":{\"subject\":25}")) {
            assertFalse(holds(sealed, secretPart), "the database sees no " + secretPart);
        }
        assertEquals(LINE, crypto.openRecord(7, sealed));
        String words = crypto.comment("s-1", WORDS);
        assertFalse(holds(words, "Clear and well argued"));
        assertEquals(WORDS, crypto.openComment("s-1", words));
    }

    @Test
    void theSameLineInTheSamePlaceGivesTheSameBytesSoACopiedLineIsRecognised() {
        assertEquals(crypto.comment("s-1", WORDS), new OffsiteCrypto(secret, "video-demo").comment("s-1", WORDS));
        assertNotEquals(crypto.comment("s-1", WORDS), crypto.comment("s-2", WORDS), "another place, another nonce");
        assertNotEquals(crypto.record(1, LINE), crypto.record(1, LINE + " "), "another line, another nonce");
    }

    @Test
    void aChangedByteAMovedLineAnotherEventOrAnotherKeyIsRefused() {
        String sealed = crypto.record(7, LINE);
        byte[] raw = Base64.getDecoder().decode(sealed.substring(OffsiteCrypto.PREFIX.length()));
        raw[raw.length - 1] ^= 1;
        String changed = OffsiteCrypto.PREFIX + Base64.getEncoder().encodeToString(raw);
        assertThrows(IllegalStateException.class, () -> crypto.openRecord(7, changed));
        assertThrows(IllegalStateException.class, () -> crypto.openRecord(8, sealed), "moved to another position");
        assertThrows(IllegalStateException.class, () -> new OffsiteCrypto(secret, "other-event").openRecord(7, sealed));
        assertThrows(IllegalStateException.class, () -> new OffsiteCrypto(key(), "video-demo").openRecord(7, sealed));
        String words = crypto.comment("s-1", WORDS);
        assertThrows(IllegalStateException.class, () -> crypto.openComment("s-2", words), "words given to another score");
    }

    @Test
    void aLineWrittenBeforeEncryptionIsReadAsItIs() {
        assertEquals(LINE, crypto.openRecord(0, LINE));
    }

    @Test
    void theKeyIsThirtyTwoBytesOfBase64AndTheMessageNeverRepeatsIt() {
        String good = Base64.getEncoder().encodeToString(secret);
        assertEquals(32, OffsiteCrypto.parseKey(good).length);
        IllegalArgumentException shortKey = assertThrows(IllegalArgumentException.class,
                () -> OffsiteCrypto.parseKey(Base64.getEncoder().encodeToString(new byte[16])));
        assertFalse(shortKey.getMessage().contains("AAAA"));
        assertThrows(IllegalArgumentException.class, () -> OffsiteCrypto.parseKey("not base64 !"));
    }

    /** A database in memory that keeps exactly what it is sent, like the real tables. */
    static final class Database implements OffsiteStore {
        final Map<Long, RecordLine> records = new LinkedHashMap<>();
        final Map<String, String> comments = new LinkedHashMap<>();

        @Override
        public long nextPosition() {
            return records.size();
        }

        @Override
        public void write(List<RecordLine> rs, List<CommentLine> cs) throws OffsiteMismatch {
            for (RecordLine r : rs) {
                RecordLine old = records.putIfAbsent(r.position(), r);
                if (old != null && !old.hash().equals(r.hash())) {
                    throw new OffsiteMismatch("record " + r.position() + " differs in the copy");
                }
            }
            for (CommentLine c : cs) {
                String old = comments.putIfAbsent(c.scoreId(), c.line());
                if (old != null && !old.equals(c.line())) {
                    throw new OffsiteMismatch("the words of " + c.scoreId() + " differ in the copy");
                }
            }
        }

        @Override
        public List<String> recordLines() {
            return records.values().stream().map(RecordLine::line).toList();
        }

        @Override
        public List<String> commentLines() {
            return new ArrayList<>(comments.values());
        }

        @Override
        public List<CommentLine> commentRows() {
            List<CommentLine> rows = new ArrayList<>();
            comments.forEach((id, line) -> rows.add(new CommentLine(id, line)));
            return rows;
        }
    }

    @Test
    void theStoreSendsOnlyEncryptedLinesAndReadsThemBack() throws Exception {
        Database db = new Database();
        EncryptedOffsiteStore store = new EncryptedOffsiteStore(db, crypto);
        store.write(List.of(new OffsiteStore.RecordLine(0, "h0", LINE)), List.of(new OffsiteStore.CommentLine("s-1", WORDS)));
        store.write(List.of(new OffsiteStore.RecordLine(0, "h0", LINE)), List.of(new OffsiteStore.CommentLine("s-1", WORDS)));
        assertTrue(db.recordLines().get(0).startsWith(OffsiteCrypto.PREFIX));
        assertTrue(db.commentLines().get(0).startsWith(OffsiteCrypto.PREFIX));
        assertEquals(List.of(LINE), store.recordLines());
        assertEquals(List.of(WORDS), store.commentLines());
        assertThrows(OffsiteStore.OffsiteMismatch.class, () -> store.write(List.of(),
                List.of(new OffsiteStore.CommentLine("s-1", WORDS.replace("Clear", "Vague")))), "changed words are still caught");
    }
}
