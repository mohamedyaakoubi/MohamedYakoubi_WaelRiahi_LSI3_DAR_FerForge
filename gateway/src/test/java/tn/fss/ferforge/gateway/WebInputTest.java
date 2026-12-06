package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.SignedScore;

/** What a browser may send, and everything that is refused before the server is called (threat model T60, T67). */
class WebInputTest {

    private static final byte[] SIGNATURE = new byte[64];

    static {
        Arrays.fill(SIGNATURE, (byte) 7);
    }

    static Map<String, Object> evaluation() {
        Map<String, Object> words = new HashMap<>(Map.of("comments", Map.of("subject", "fine\nand\tclear"),
                "works", "it works", "improve", "the video", "bonus", Map.of("more-technologies", "four of them")));
        return new HashMap<>(Map.of("scoreId", "s-1_A", "roundId", "R1", "teamId", "team-01", "judgeId", "rev-1",
                "marks", Map.of("subject", 25), "feedback", words, "nonce", "ab12",
                "signature", Base64.getEncoder().encodeToString(SIGNATURE)));
    }

    private static void refused(String reasonPart, Map<String, Object> body) {
        String reason = assertThrows(WebInput.Refused.class, () -> WebInput.evaluation(body)).getMessage();
        assertTrue(reason.contains(reasonPart), reason);
    }

    private static Map<String, Object> with(String field, Object value) {
        Map<String, Object> body = evaluation();
        body.put(field, value);
        return body;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> withWords(String field, Object value) {
        Map<String, Object> body = evaluation();
        ((Map<String, Object>) body.get("feedback")).put(field, value);
        return body;
    }

    @Test
    void aGoodEvaluationPassesUnchanged() {
        SignedScore s = WebInput.evaluation(evaluation());
        assertEquals("s-1_A", s.scoreId());
        assertEquals("R1", s.roundId());
        assertEquals("team-01", s.teamId());
        assertEquals("rev-1", s.judgeId());
        assertEquals("ab12", s.nonce());
        assertEquals(Map.of("subject", 25), s.marks());
        assertEquals(Map.of("subject", "fine\nand\tclear"), s.feedback().comments());
        assertEquals("it works", s.feedback().works());
        assertEquals("the video", s.feedback().improve());
        assertEquals(Map.of("more-technologies", "four of them"), s.feedback().bonus());
        assertArrayEquals(SIGNATURE, s.signature());
    }

    @Test
    void missingAndExtraFieldsAreRefused() {
        Map<String, Object> missing = evaluation();
        missing.remove("nonce");
        refused("exactly", missing);
        refused("exactly", with("admin", true));
        refused("exactly", withWords("extra", "x"));
    }

    @Test
    void wrongTypesAreRefused() {
        refused("roundId must be text", with("roundId", 1));
        refused("marks must be an object", with("marks", "x"));
        refused("feedback must be an object", with("feedback", 3));
        refused("works must be text", withWords("works", 3));
        refused("subject must be text", withWords("comments", Map.of("subject", 3)));
    }

    @Test
    void idsHoldOnlyIdCharactersAndHaveALimit() {
        refused("scoreId", with("scoreId", "a b"));
        refused("scoreId", with("scoreId", ""));
        refused("teamId", with("teamId", "<b>"));
        refused("longer than 64", with("judgeId", "a".repeat(65)));
        assertEquals(64, WebInput.evaluation(with("judgeId", "a".repeat(64))).judgeId().length());
    }

    @Test
    void marksAreWholeTenthsInRange() {
        for (Object bad : new Object[] {-1, 10_001, 2.5, "25", 5_000_000_000L, true}) {
            refused("whole number", with("marks", Map.of("subject", bad)));
        }
        assertEquals(0, WebInput.evaluation(with("marks", Map.of("subject", 0))).marks().get("subject"));
        assertEquals(10_000, WebInput.evaluation(with("marks", Map.of("subject", 10_000))).marks().get("subject"));
        refused("criterion id", with("marks", Map.of("__proto__", 1)));
    }

    @Test
    void mapsHaveAtMost64Entries() {
        Map<String, Object> marks = new HashMap<>();
        for (int i = 0; i < 64; i++) {
            marks.put("c" + i, 1);
        }
        assertEquals(64, WebInput.evaluation(with("marks", marks)).marks().size());
        marks.put("c64", 1);
        refused("too many entries", with("marks", marks));
    }

    @Test
    void textLimitsMatchTheServers() {
        WebInput.evaluation(withWords("works", "a".repeat(2_000)));
        refused("works is longer", withWords("works", "a".repeat(2_001)));
        WebInput.evaluation(withWords("comments", Map.of("subject", "a".repeat(1_000))));
        refused("subject is longer", withWords("comments", Map.of("subject", "a".repeat(1_001))));
        WebInput.evaluation(withWords("bonus", Map.of("box", "a".repeat(200))));
        refused("box is longer", withWords("bonus", Map.of("box", "a".repeat(201))));
        refused("an id in bonus", withWords("bonus", Map.of("BOX", "a")));
    }

    @Test
    void brokenAndControlCharactersAreRefused() {
        String high = String.valueOf((char) 0xD83D);
        String low = String.valueOf((char) 0xDC4D);
        assertTrue(WebInput.wellFormed("ok " + high + low + " end", false));
        assertFalse(WebInput.wellFormed("x" + high, true));
        assertFalse(WebInput.wellFormed(high + "x", true));
        assertFalse(WebInput.wellFormed(low + "x", true));
        assertFalse(WebInput.wellFormed(high + low + high, true));
        assertFalse(WebInput.wellFormed(high + low + (char) 7, true));
        for (char allowed : new char[] {'\n', '\r', '\t'}) {
            assertTrue(WebInput.wellFormed("a" + allowed, true));
            assertFalse(WebInput.wellFormed("a" + allowed, false));
        }
        for (char never : new char[] {0, 7, 0x1F, 0x7F, 0x85}) {
            assertFalse(WebInput.wellFormed("a" + never, true));
        }
        refused("works has a control", withWords("works", "a" + (char) 0));
        refused("improve has a control", withWords("improve", high));
        refused("comments has a control", withWords("comments", Map.of("subject", "a" + (char) 0)));
        refused("bonus has a control", withWords("bonus", Map.of("box", "two\nlines")));
    }

    @Test
    void aSignatureIs64BytesOfBase64() {
        refused("base64", with("signature", "***"));
        refused("64 bytes", with("signature", Base64.getEncoder().encodeToString(new byte[63])));
        refused("longer than 100", with("signature", "A".repeat(101)));
    }

    @Test
    void anEnrollmentIsACodeAndAnEd25519Key() {
        String key = Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic());
        assertEquals(new WebInput.Enrollment("ABCD-EF 23", key), WebInput.enrollment(Map.of("code", "ABCD-EF 23", "publicKey", key)));
        assertThrows(WebInput.Refused.class, () -> WebInput.enrollment(Map.of("code", "a<b", "publicKey", key)));
        assertThrows(WebInput.Refused.class, () -> WebInput.enrollment(Map.of("code", "", "publicKey", key)));
        assertThrows(WebInput.Refused.class, () -> WebInput.enrollment(Map.of("code", "ABC", "publicKey", "AAAA")));
        assertThrows(WebInput.Refused.class, () -> WebInput.enrollment(Map.of("code", "ABC", "publicKey", key, "judgeId", "x")));
    }

    @Test
    void aReadRequestHasItsThreeFields() {
        String signature = Base64.getEncoder().encodeToString(SIGNATURE);
        WebInput.FeedbackRequest r = WebInput.feedbackRequest(Map.of("judgeId", "rev-1", "challenge", "a_b-C", "signature", signature));
        assertEquals("rev-1", r.judgeId());
        assertEquals("a_b-C", r.challenge());
        assertArrayEquals(SIGNATURE, r.signature());
        assertThrows(WebInput.Refused.class, () -> WebInput.feedbackRequest(
                Map.of("judgeId", "rev-1", "challenge", "a", "signature", signature, "teamId", "team-02")));
    }

    @Test
    void afterIsAWholeNumber() {
        assertEquals(0, WebInput.after(null));
        assertEquals(0, WebInput.after(""));
        assertEquals(1209, WebInput.after("1209"));
        assertEquals(999_999_999_999_999_999L, WebInput.after("9".repeat(18)));
        for (String bad : new String[] {"-1", "1.5", "x", "/", ":", "9".repeat(19)}) {
            assertThrows(WebInput.Refused.class, () -> WebInput.after(bad));
        }
    }

    private static Map<String, Object> read(String json) {
        return WebJson.read(json.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void theJsonReaderHasLimitsAndNeverQuotesTheSender() {
        assertEquals(Map.of("a", 1), read("{\"a\":1}"));
        assertThrows(IllegalArgumentException.class, () -> WebJson.read(null));
        for (String bad : new String[] {"", "null", "[]", "3", "{", "{\"a\":1}{}", "{\"a\":1,\"a\":2}", "{\"a\":NaN}",
                "{\"a\":" + "[".repeat(6) + "]".repeat(6) + "}", "{\"a\":" + "9".repeat(16) + "}", "{\"a\":\"" + "x".repeat(8_001) + "\"}"}) {
            assertThrows(IllegalArgumentException.class, () -> read(bad), bad);
        }
        read("{\"a\":" + "[".repeat(5) + "]".repeat(5) + "}");
        String reason = assertThrows(IllegalArgumentException.class, () -> read("{\"a\":secret-text}")).getMessage();
        assertFalse(reason.contains("secret"), reason);
        byte[] big = new byte[WebJson.MAX_BODY_BYTES + 1];
        Arrays.fill(big, (byte) ' ');
        big[0] = '{';
        big[1] = '}';
        assertEquals("the request is too large", assertThrows(IllegalArgumentException.class, () -> WebJson.read(big)).getMessage());
        assertEquals(Map.of(), WebJson.read(Arrays.copyOf(big, WebJson.MAX_BODY_BYTES)));
    }
}
