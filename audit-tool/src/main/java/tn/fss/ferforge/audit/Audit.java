package tn.fss.ferforge.audit;

import java.util.ArrayList;
import java.util.Base64;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.record.RecordChain;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;

/**
 * Checks a copy of the record with no secret and no server (design F10; threat model T43 to T45).
 * The chain first: if one record does not verify, nothing after it can be trusted and the audit
 * stops there. Then every score against the key its judge enrolled with, every record of an
 * organizer command against the organizer's key, and, when the comments file is given, every
 * comment against the fingerprint the judge signed. The keys come from the record itself.
 */
public final class Audit {

    /** What was checked, and every problem found, in record order. */
    public record Report(int records, String head, int scores, int scoresVerified, int commandsVerified,
                         int commandsUnsigned, boolean commentsGiven, int commentsMatched, List<String> problems) {
        public boolean ok() {
            return problems.isEmpty();
        }
    }

    /** The record types an organizer command writes, with that command's name. */
    private static final Map<String, String> COMMAND_OF = Map.ofEntries(Map.entry("event-created", "create-event"),
            Map.entry("code-issued", "issue-codes"), Map.entry("code-revoked", "revoke-code"), Map.entry("team-on-time", "set-on-time"),
            Map.entry("round-opened", "open-round"), Map.entry("round-extended", "extend-round"),
            Map.entry("round-closed", "close-round"), Map.entry("ranking-chosen", "choose-ranking"),
            Map.entry("digest-approved", "approve-digest"), Map.entry("event-ended", "end-event"),
            Map.entry("space-created", "create-space"));

    private Audit() {}

    /** {@code commentLines} may be null: the comments are then not checked. */
    public static Report check(List<String> recordLines, List<String> commentLines) {
        List<String> problems = new ArrayList<>();
        List<RecordChain.Link> links;
        try {
            links = RecordChain.verify(recordLines);
        } catch (IllegalStateException e) {
            problems.add("chain: " + e.getMessage());
            return new Report(0, "", 0, 0, 0, 0, commentLines != null, 0, problems);
        }
        String organizerKey = null;
        Map<String, String> judgeKeys = new HashMap<>();
        Map<String, String> feedbackHashes = new LinkedHashMap<>();
        int scores = 0;
        int scoresVerified = 0;
        int commandsVerified = 0;
        int commandsUnsigned = 0;
        for (RecordChain.Link link : links) {
            Map<String, Object> p = link.payload();
            String where = "record " + link.position() + ": ";
            switch (link.type()) {
                case "organizer-enrolled" -> organizerKey = (String) p.get("publicKey");
                case "judge-enrolled" -> judgeKeys.put((String) p.get("judgeId"), (String) p.get("publicKey"));
                case "score" -> {
                    scores++;
                    String scoreId = (String) p.get("scoreId");
                    String judgeId = (String) p.get("judgeId");
                    feedbackHashes.put(scoreId, (String) p.get("feedbackHash"));
                    String key = judgeKeys.get(judgeId);
                    if (key == null) {
                        problems.add(where + "score " + scoreId + " comes from " + judgeId + ", who never enrolled");
                    } else if (scoreSigned(p, key)) {
                        scoresVerified++;
                    } else {
                        problems.add(where + "score " + scoreId + " is not signed by " + judgeId);
                    }
                }
                default -> { }
            }
            String expected = COMMAND_OF.get(link.type());
            if (expected == null) {
                continue;
            }
            if (!(p.get("command") instanceof Map<?, ?> command)) {
                commandsUnsigned++; // written before records carried their command
                continue;
            }
            String problem = commandProblem(link.type(), expected, p, command, organizerKey);
            if (problem == null) {
                commandsVerified++;
            } else {
                problems.add(where + problem);
            }
        }
        int commentsMatched = commentLines == null ? 0 : checkComments(commentLines, feedbackHashes, problems);
        String head = links.isEmpty() ? RecordChain.GENESIS : links.get(links.size() - 1).hash();
        return new Report(links.size(), head, scores, scoresVerified, commandsVerified, commandsUnsigned, commentLines != null,
                commentsMatched, problems);
    }

    @SuppressWarnings("unchecked")
    private static boolean scoreSigned(Map<String, Object> p, String judgeKey) {
        try {
            Map<String, Integer> marks = new HashMap<>();
            ((Map<String, Object>) p.get("marks")).forEach((k, v) -> marks.put(k, ((Number) v).intValue()));
            byte[] bytes = ScorePayload.signedBytes((String) p.get("scoreId"), (String) p.get("roundId"), (String) p.get("teamId"),
                    (String) p.get("judgeId"), marks, (List<String>) p.get("bonus"), (String) p.get("feedbackHash"),
                    (String) p.get("nonce"));
            return Ed25519Keys.verify(judgeKey, bytes, Base64.getDecoder().decode((String) p.get("signature")));
        } catch (RuntimeException e) {
            return false; // a missing or mistyped field is not signed data
        }
    }

    private static String commandProblem(String type, String expected, Map<String, Object> p, Map<?, ?> c, String organizerKey) {
        try {
            SignedCommand command = new SignedCommand((String) c.get("name"), (String) c.get("argsJson"),
                    ((Number) c.get("seq")).longValue(), Base64.getDecoder().decode((String) c.get("signature")));
            if (!expected.equals(command.name())) {
                return type + " carries a " + command.name() + " command";
            }
            if (p.get("seq") instanceof Number seq && seq.longValue() != command.seq()) {
                return "the command number " + command.seq() + " does not match the record's " + seq.longValue();
            }
            if (organizerKey == null || !CommandPayload.verify(command, organizerKey)) {
                return "the command of " + type + " is not signed by the organizer";
            }
            if (type.equals("ranking-chosen") && !sameChoice(p, CanonicalJson.read(command.argsJson()))) {
                return "the recorded ranking choice is not the one the organizer signed"; // T57
            }
            if (type.equals("digest-approved") && !sameDigest(p, CanonicalJson.read(command.argsJson()))) {
                return "the recorded digest is not the one the organizer approved"; // T74
            }
            return null;
        } catch (RuntimeException e) {
            return "the command of " + type + " cannot be read";
        }
    }

    /** The approval names the same round, team and digest fingerprint as the organizer's signed command. */
    private static boolean sameDigest(Map<String, Object> recorded, Map<String, Object> signed) {
        return java.util.Objects.equals(recorded.get("roundId"), signed.get("roundId"))
                && java.util.Objects.equals(recorded.get("teamId"), signed.get("teamId"))
                && java.util.Objects.equals(recorded.get("digestHash"), signed.get("digestHash"));
    }

    private static boolean sameChoice(Map<String, Object> recorded, Map<String, Object> signed) {
        return List.of("roundId", "ranking", "reportHash").stream()
                .allMatch(field -> recorded.get(field) != null && recorded.get(field).equals(signed.get(field)));
    }

    @SuppressWarnings("unchecked")
    private static int checkComments(List<String> commentLines, Map<String, String> feedbackHashes, List<String> problems) {
        int matched = 0;
        for (String line : commentLines) {
            if (line.isBlank()) {
                continue;
            }
            String scoreId = "?";
            try {
                Map<String, Object> m = CanonicalJson.read(line);
                scoreId = (String) m.get("scoreId");
                Feedback words = new Feedback((Map<String, String>) m.get("comments"), (String) m.get("works"),
                        (String) m.get("improve"), (Map<String, String>) m.get("bonus"));
                String signed = feedbackHashes.get(scoreId);
                if (signed == null) {
                    problems.add("comments of " + scoreId + " belong to no score in the record");
                } else if (!signed.equals(ScorePayload.feedbackHash(words))) {
                    problems.add("comments of " + scoreId + " do not match the fingerprint in the record");
                } else {
                    matched++;
                }
            } catch (RuntimeException e) {
                problems.add("comments of " + scoreId + " cannot be read");
            }
        }
        return matched;
    }

    /** The report as lines for a person, the last one saying whether anything is wrong. */
    public static List<String> describe(Report r, String name) {
        List<String> text = new ArrayList<>();
        text.add("Fer forge audit of " + name); // plain ASCII: a Windows console garbled the accent (issue #5)
        if (r.records() == 0 && !r.ok()) {
            text.add("chain: broken, nothing after the first bad record can be trusted");
        } else {
            text.add("chain: " + r.records() + " records, ok; head fingerprint " + r.head());
            text.add("judges' signatures: " + r.scoresVerified() + " of " + r.scores() + " scores verified");
            text.add("organizer's signatures: " + r.commandsVerified() + " records verified, " + r.commandsUnsigned()
                    + " written before commands were recorded");
            text.add(r.commentsGiven() ? "comments: " + r.commentsMatched() + " match the fingerprints the judges signed"
                    : "comments: not checked (no comments file given)");
        }
        if (r.ok()) {
            text.add("problems: none");
        } else {
            text.add("problems: " + r.problems().size());
            r.problems().forEach(problem -> text.add("  " + problem));
        }
        return text;
    }
}
