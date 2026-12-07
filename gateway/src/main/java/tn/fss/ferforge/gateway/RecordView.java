package tn.fss.ferforge.gateway;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import tn.fss.ferforge.audit.Audit;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.record.RecordChain;
import tn.fss.ferforge.common.score.DigestPayload;

/**
 * The gateway's read-only view of the record and the comments (design F10, F16; ADR 0012). The two
 * files are the server's own, mounted read-only into the gateway's container: the gateway never
 * writes them and opens no port to the server for them. A file is read again only when it has
 * grown, at most once a second (threat model T65), and only up to its last line break, because the
 * server may be writing a line at that moment. The audit status is the audit tool's own check of
 * the copy read.
 */
final class RecordView {

    /** One evaluation's place: its round, its team, its marks and the fingerprint of its words. */
    record Score(String scoreId, String roundId, String teamId, Map<String, Integer> marks, String feedbackHash) {}

    /** An enrolled reviewer: the key they enrolled with and their own team ("" for a judge with none). */
    record Reviewer(String publicKey, String ownTeam) {}

    /**
     * What the audit found, in numbers only: problem texts may name judges, so they stay private.
     * {@code firstProblemAt} is the position of the first record with a problem, or -1.
     */
    record Status(boolean ok, int records, String head, int scores, int scoresVerified, int commandsVerified,
                  int commandsUnsigned, int commentsMatched, int problems, long firstProblemAt) {

        Map<String, Object> toMap() {
            Map<String, Object> m = new HashMap<>();
            m.put("ok", ok);
            m.put("records", records);
            m.put("head", head);
            m.put("scores", scores);
            m.put("scoresVerified", scoresVerified);
            m.put("commandsVerified", commandsVerified);
            m.put("commandsUnsigned", commandsUnsigned);
            m.put("commentsMatched", commentsMatched);
            m.put("problems", problems);
            m.put("firstProblemAt", firstProblemAt);
            return m;
        }
    }

    /** Everything read at one moment. Immutable. */
    record Snapshot(List<RecordChain.Link> links, Status status, Map<String, Reviewer> reviewers, List<Score> scores,
                    Map<String, Feedback> words, Map<String, List<String>> digests) {

        Snapshot(List<RecordChain.Link> links, Status status, Map<String, Reviewer> reviewers, List<Score> scores,
                 Map<String, Feedback> words) {
            this(links, status, reviewers, scores, words, Map.of());
        }

        /** The approved digest of a team in a round, sentence by sentence; empty if none. */
        List<String> digest(String roundId, String teamId) {
            return digests.getOrDefault(roundId + "|" + teamId, List.of());
        }
    }

    static final long MIN_INTERVAL_NANOS = 1_000_000_000L;
    private static final Pattern PROBLEM_AT = Pattern.compile("record (\\d+)");

    private final Path journal;
    private final Path comments;
    private final Path digests; // null: no digests file
    private final LongSupplier nanos;
    private Snapshot snapshot = new Snapshot(List.of(), new Status(true, 0, RecordChain.GENESIS, 0, 0, 0, 0, 0, 0, -1),
            Map.of(), List.of(), Map.of());
    private long readSize = -1;
    private long readAtNanos;
    private boolean everRead;

    RecordView(Path journal, Path comments, LongSupplier nanos) {
        this(journal, comments, null, nanos);
    }

    RecordView(Path journal, Path comments, Path digests, LongSupplier nanos) {
        this.journal = journal;
        this.comments = comments;
        this.digests = digests;
        this.nanos = nanos;
    }

    /** The latest snapshot, read again first if the record grew and a second has passed. */
    synchronized Snapshot snapshot() {
        if (everRead && nanos.getAsLong() - readAtNanos < MIN_INTERVAL_NANOS) {
            return snapshot;
        }
        return fresh();
    }

    /**
     * The snapshot read again now if the record grew, whatever the time since the last read: used
     * right after an enrollment, whose record entry must be seen to answer with the reviewer's team.
     */
    synchronized Snapshot fresh() {
        long now = nanos.getAsLong();
        long size = journal.toFile().length(); // 0 while there is no file
        if (everRead && size == readSize) {
            return snapshot;
        }
        readAtNanos = now;
        everRead = true;
        try {
            // the record first: the server writes the words before the record, so every score read
            // here has its words in the comments file read next
            List<String> recordLines = completeLines(journal);
            List<String> commentLines = completeLines(comments);
            // the server writes a digest's text before the record names it, as with the words
            snapshot = build(recordLines, commentLines, digests == null ? List.of() : completeLines(digests));
            readSize = size;
        } catch (IOException e) {
            // keep the last good snapshot; the next call tries again
        }
        return snapshot;
    }

    /** The lines of a file up to its last line break; a missing file has none. */
    static List<String> completeLines(Path file) throws IOException {
        if (!Files.exists(file)) {
            return List.of();
        }
        byte[] bytes = Files.readAllBytes(file);
        int end = bytes.length;
        while (end > 0 && bytes[end - 1] != '\n') {
            end--;
        }
        String text = new String(bytes, 0, end, StandardCharsets.UTF_8);
        List<String> lines = new ArrayList<>();
        for (String line : text.split("\n")) {
            if (!line.isBlank()) {
                lines.add(line);
            }
        }
        return lines;
    }

    static Snapshot build(List<String> recordLines, List<String> commentLines) {
        return build(recordLines, commentLines, List.of());
    }

    @SuppressWarnings("unchecked")
    static Snapshot build(List<String> recordLines, List<String> commentLines, List<String> digestLines) {
        List<RecordChain.Link> links;
        try {
            links = RecordChain.verify(recordLines);
        } catch (IllegalStateException e) {
            links = List.of();
        }
        Map<String, String> ownTeams = new HashMap<>();
        Map<String, Reviewer> reviewers = new HashMap<>();
        List<Score> scores = new ArrayList<>();
        Set<String> scoreIds = new HashSet<>();
        Map<String, String> approved = new HashMap<>(); // round|team -> fingerprint the organizer approved
        for (RecordChain.Link link : links) {
            Map<String, Object> p = link.payload();
            switch (link.type()) {
                case "code-issued" -> ownTeams.put(String.valueOf(p.get("judgeId")), p.get("ownTeam") instanceof String t ? t : "");
                case "judge-enrolled" -> {
                    String judgeId = String.valueOf(p.get("judgeId"));
                    reviewers.put(judgeId, new Reviewer(String.valueOf(p.get("publicKey")), ownTeams.getOrDefault(judgeId, "")));
                }
                case "score" -> {
                    Map<String, Integer> marks = new TreeMap<>();
                    if (p.get("marks") instanceof Map<?, ?> m) {
                        m.forEach((k, v) -> {
                            if (k instanceof String key && v instanceof Number n) {
                                marks.put(key, n.intValue());
                            }
                        });
                    }
                    Score s = new Score(String.valueOf(p.get("scoreId")), String.valueOf(p.get("roundId")),
                            String.valueOf(p.get("teamId")), Map.copyOf(marks), String.valueOf(p.get("feedbackHash")));
                    scores.add(s);
                    scoreIds.add(s.scoreId());
                }
                case "event-ended" -> { // an ended event's reviewers and comments are set aside, never mixed into the next
                    ownTeams.clear();
                    reviewers.clear();
                    scores.clear();
                    approved.clear();
                }
                case "digest-approved" -> approved.put(p.get("roundId") + "|" + p.get("teamId"), String.valueOf(p.get("digestHash")));
                default -> { }
            }
        }
        // words of a score whose record entry is not written yet are left for the next read
        List<String> recorded = new ArrayList<>();
        Map<String, Feedback> words = new HashMap<>();
        for (String line : commentLines) {
            try {
                Map<String, Object> m = CanonicalJson.read(line);
                if (!scoreIds.contains(m.get("scoreId"))) {
                    continue;
                }
                words.put((String) m.get("scoreId"), new Feedback((Map<String, String>) m.get("comments"),
                        (String) m.get("works"), (String) m.get("improve"), (Map<String, String>) m.get("bonus")));
            } catch (RuntimeException e) {
                // an unreadable line goes to the audit, which reports it
            }
            recorded.add(line);
        }
        Audit.Report report = Audit.check(recordLines, recorded);
        long firstProblemAt = -1;
        if (!report.problems().isEmpty()) {
            Matcher m = PROBLEM_AT.matcher(report.problems().get(0));
            firstProblemAt = m.find() ? Long.parseLong(m.group(1)) : -1;
        }
        Status status = new Status(report.ok(), report.records(), report.head(), report.scores(), report.scoresVerified(),
                report.commandsVerified(), report.commandsUnsigned(), report.commentsMatched(), report.problems().size(),
                firstProblemAt);
        return new Snapshot(List.copyOf(links), status, Map.copyOf(reviewers), List.copyOf(scores), Map.copyOf(words),
                approvedDigests(digestLines, approved));
    }

    /**
     * The digests the record says the organizer approved, whose text matches the approved
     * fingerprint (threat model T74): a line edited by hand, or not approved, is never shown.
     */
    @SuppressWarnings("unchecked")
    static Map<String, List<String>> approvedDigests(List<String> digestLines, Map<String, String> approved) {
        Map<String, List<String>> shown = new HashMap<>();
        for (String line : digestLines) {
            try {
                Map<String, Object> m = CanonicalJson.read(line);
                String roundId = (String) m.get("roundId");
                String teamId = (String) m.get("teamId");
                List<Map<String, String>> sentences = (List<Map<String, String>>) m.get("sentences");
                String hash = DigestPayload.fingerprint(roundId, teamId, sentences);
                if (hash.equals(approved.get(roundId + "|" + teamId))) {
                    shown.put(roundId + "|" + teamId, sentences.stream().map(s -> s.get("text")).toList());
                }
            } catch (RuntimeException e) {
                // an unreadable line is not shown
            }
        }
        return Map.copyOf(shown);
    }
}
