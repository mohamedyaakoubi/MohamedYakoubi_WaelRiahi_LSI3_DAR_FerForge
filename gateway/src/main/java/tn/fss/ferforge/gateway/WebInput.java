package tn.fss.ferforge.gateway;

import java.security.GeneralSecurityException;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CheckRequest;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.grid.Grids;

/**
 * Checks what a browser sends before anything reaches the score server (threat model T67; ASVS
 * v5.0.0-2.2.1, 15.3.3, 15.3.5): only the listed fields, each of the expected type, within its
 * limit. Texts must be well-formed (no lone surrogate character), and hold no control character
 * except tab and line breaks where those are allowed: the browser and the server must turn a text
 * into the same signed bytes. The limits match the server's (design section 10); the server checks
 * every grid rule again whatever passes here.
 */
final class WebInput {

    /** A refused input, with a reason that is safe to send back (it never quotes the input). */
    static final class Refused extends IllegalArgumentException {
        Refused(String reason) {
            super(reason);
        }
    }

    /** A reviewer's request to read their own team's comments (ADR 0018). */
    record FeedbackRequest(String judgeId, String challenge, byte[] signature) {}

    /** A one-time code and the public key the browser made for it. */
    record Enrollment(String code, String publicKey) {}

    static final int MAX_ID = 64;
    static final int MAX_CODE = 64;
    static final int MAX_ENTRIES = 64;
    static final int MAX_MARK = 10_000;
    static final int MAX_COMMENT = 1_000;
    static final int MAX_FINAL_PART = 2_000;
    static final int MAX_JUSTIFICATION = 200;
    static final int SIGNATURE_BYTES = 64;
    /** Base64 of an Ed25519 public key in its X.509 form (44 bytes), as WebCrypto exports "spki". */
    static final int PUBLIC_KEY_CHARS = 60;

    private static final Pattern TEXT_ID = Pattern.compile("[A-Za-z0-9_.:-]{1," + MAX_ID + "}");
    private static final Pattern SCORE_ID = Pattern.compile("[A-Za-z0-9_-]{1," + MAX_ID + "}");
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9 -]{1," + MAX_CODE + "}");

    private WebInput() {}

    static Enrollment enrollment(Map<String, Object> body) {
        exactly(body, Set.of("code", "publicKey"));
        String code = text(body, "code", MAX_CODE);
        if (!CODE.matcher(code).matches()) {
            throw new Refused("the code has characters a code never has");
        }
        String key = text(body, "publicKey", PUBLIC_KEY_CHARS);
        try {
            Ed25519Keys.decodePublic(key);
        } catch (GeneralSecurityException | IllegalArgumentException e) {
            throw new Refused("publicKey is not an Ed25519 public key");
        }
        return new Enrollment(code, key);
    }

    static SignedScore evaluation(Map<String, Object> body) {
        exactly(body, Set.of("scoreId", "roundId", "teamId", "judgeId", "marks", "feedback", "nonce", "signature"));
        String scoreId = text(body, "scoreId", MAX_ID);
        if (!SCORE_ID.matcher(scoreId).matches()) {
            throw new Refused("scoreId may hold only letters, digits, - and _");
        }
        String roundId = id(body, "roundId");
        String teamId = id(body, "teamId");
        String judgeId = id(body, "judgeId");
        String nonce = id(body, "nonce");
        Map<String, Integer> marks = marks(map(body, "marks"));
        Map<String, Object> words = map(body, "feedback");
        exactly(words, Set.of("comments", "works", "improve", "bonus"));
        Map<String, String> comments = texts(map(words, "comments"), MAX_COMMENT, true, "comments");
        String works = checked(text(words, "works", MAX_FINAL_PART), true, "works");
        String improve = checked(text(words, "improve", MAX_FINAL_PART), true, "improve");
        Map<String, String> bonus = texts(map(words, "bonus"), MAX_JUSTIFICATION, false, "bonus");
        byte[] signature = signature(body);
        return new SignedScore(scoreId, roundId, teamId, judgeId, marks, new Feedback(comments, works, improve, bonus),
                nonce, signature);
    }

    /** A reviewer's signed comment check (design F14 a): the same fields the judge app signs. */
    static CheckRequest checkRequest(Map<String, Object> body) {
        exactly(body, Set.of("judgeId", "requestId", "criterionId", "markTenths", "comment", "nonce", "signature"));
        String judgeId = id(body, "judgeId");
        String requestId = id(body, "requestId");
        String criterionId = id(body, "criterionId");
        if (!(body.get("markTenths") instanceof Integer mark) || mark < 0 || mark > MAX_MARK) {
            throw new Refused("markTenths must be a whole number of tenths from 0 to " + MAX_MARK);
        }
        String comment = checked(text(body, "comment", MAX_COMMENT), true, "comment");
        String nonce = id(body, "nonce");
        return new CheckRequest(judgeId, requestId, criterionId, mark, comment, nonce, signature(body));
    }

    static FeedbackRequest feedbackRequest(Map<String, Object> body) {
        exactly(body, Set.of("judgeId", "challenge", "signature"));
        return new FeedbackRequest(id(body, "judgeId"), id(body, "challenge"), signature(body));
    }

    /** The number after which a client wants events, from a query value: digits only, at most 18. */
    static long after(String value) {
        if (value == null || value.isEmpty()) {
            return 0;
        }
        if (value.length() > 18 || !value.chars().allMatch(c -> c >= '0' && c <= '9')) {
            throw new Refused("after must be a whole number");
        }
        return Long.parseLong(value);
    }

    /** True if the text has no lone surrogate and no control character but those allowed. */
    static boolean wellFormed(String text, boolean lineBreaksAllowed) {
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (Character.isHighSurrogate(ch)) {
                if (i + 1 >= text.length() || !Character.isLowSurrogate(text.charAt(i + 1))) {
                    return false;
                }
                i++;
            } else if (Character.isLowSurrogate(ch)) {
                return false;
            } else if (Character.isISOControl(ch) && !(lineBreaksAllowed && (ch == '\n' || ch == '\r' || ch == '\t'))) {
                return false;
            }
        }
        return true;
    }

    // ------------------------------------------------------------------ helpers

    private static void exactly(Map<String, Object> map, Set<String> fields) {
        if (!map.keySet().equals(fields)) {
            throw new Refused("expected exactly the fields " + fields.stream().sorted().toList());
        }
    }

    private static String text(Map<String, Object> map, String field, int max) {
        if (!(map.get(field) instanceof String s)) {
            throw new Refused(field + " must be text");
        }
        if (s.length() > max) {
            throw new Refused(field + " is longer than " + max + " characters");
        }
        return s;
    }

    private static String id(Map<String, Object> map, String field) {
        String s = text(map, field, MAX_ID);
        if (!TEXT_ID.matcher(s).matches()) {
            throw new Refused(field + " has characters an id never has");
        }
        return s;
    }

    private static String checked(String s, boolean lineBreaksAllowed, String field) {
        if (!wellFormed(s, lineBreaksAllowed)) {
            throw new Refused(field + " has a control character or a broken character");
        }
        return s;
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Object> map(Map<String, Object> map, String field) {
        if (!(map.get(field) instanceof Map<?, ?> m)) {
            throw new Refused(field + " must be an object");
        }
        if (m.size() > MAX_ENTRIES) {
            throw new Refused(field + " has too many entries");
        }
        return (Map<String, Object>) m;
    }

    private static Map<String, Integer> marks(Map<String, Object> raw) {
        Map<String, Integer> marks = new HashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            if (!Grids.ID.matcher(e.getKey()).matches()) {
                throw new Refused("a criterion id has characters an id never has");
            }
            if (!(e.getValue() instanceof Integer mark) || mark < 0 || mark > MAX_MARK) {
                throw new Refused("each mark must be a whole number of tenths from 0 to " + MAX_MARK);
            }
            marks.put(e.getKey(), mark);
        }
        return marks;
    }

    private static Map<String, String> texts(Map<String, Object> raw, int max, boolean lineBreaksAllowed, String field) {
        Map<String, String> out = new HashMap<>();
        for (Map.Entry<String, Object> e : raw.entrySet()) {
            if (!Grids.ID.matcher(e.getKey()).matches()) {
                throw new Refused("an id in " + field + " has characters an id never has");
            }
            out.put(e.getKey(), checked(text(raw, e.getKey(), max), lineBreaksAllowed, field));
        }
        return out;
    }

    private static byte[] signature(Map<String, Object> body) {
        String text = text(body, "signature", 100);
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(text);
        } catch (IllegalArgumentException e) {
            throw new Refused("signature must be base64");
        }
        if (bytes.length != SIGNATURE_BYTES) {
            throw new Refused("signature must be " + SIGNATURE_BYTES + " bytes");
        }
        return bytes;
    }
}
