package tn.fss.ferforge.server.core;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.score.ScorePayload;

/**
 * The words of each evaluation, kept apart from the record (threat model T26): one JSON line per
 * score id, flushed to disk before the record is written. The record holds the fingerprint the
 * judge signed; each text is checked against it when the file is read, and a changed text stops the
 * start (T27). Comments are for the team they are about, and team-facing views never show the
 * judge id (S9).
 */
public final class FeedbackStore implements AutoCloseable {

    private final FileChannel channel;
    private final Map<String, Feedback> byScore;
    private boolean broken;

    private FeedbackStore(FileChannel channel, Map<String, Feedback> byScore) {
        this.channel = channel;
        this.byScore = byScore;
    }

    @SuppressWarnings("unchecked")
    public static FeedbackStore open(Path file) throws IOException {
        Map<String, Feedback> byScore = new HashMap<>();
        if (Files.exists(file)) {
            for (String line : Files.readAllLines(file, StandardCharsets.UTF_8)) {
                if (line.isBlank()) {
                    continue;
                }
                Map<String, Object> map = CanonicalJson.read(line);
                String scoreId = (String) map.get("scoreId");
                Feedback words = new Feedback((Map<String, String>) map.get("comments"), (String) map.get("works"),
                        (String) map.get("improve"), (Map<String, String>) map.get("bonus"));
                if (!ScorePayload.feedbackHash(words).equals(map.get("hash"))) {
                    throw new IllegalStateException("the words of score " + scoreId + " do not match their fingerprint");
                }
                byScore.put(scoreId, words);
            }
        }
        FileChannel channel = FileChannel.open(file, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                StandardOpenOption.APPEND);
        return new FeedbackStore(channel, byScore);
    }

    public synchronized void append(String scoreId, Feedback words) {
        if (broken) {
            throw new IllegalStateException("an earlier write of feedback failed; restart the server");
        }
        try {
            channel.write(ByteBuffer.wrap((line(scoreId, words) + "\n").getBytes(StandardCharsets.UTF_8)));
            channel.force(true);
        } catch (IOException e) {
            broken = true;
            throw new IllegalStateException("could not write the feedback to disk", e);
        }
        byScore.put(scoreId, words);
    }

    public synchronized Optional<Feedback> get(String scoreId) {
        return Optional.ofNullable(byScore.get(scoreId));
    }

    /** The exact line of a score's words, as written to the file (for the off-site copy). */
    public synchronized Optional<String> lineOf(String scoreId) {
        return get(scoreId).map(words -> line(scoreId, words));
    }

    /** One line of the file: the score id, the fingerprint the judge signed, and the words. */
    public static String line(String scoreId, Feedback words) {
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("scoreId", scoreId);
        line.put("hash", ScorePayload.feedbackHash(words));
        line.put("comments", words.comments());
        line.put("works", words.works());
        line.put("improve", words.improve());
        line.put("bonus", words.bonus());
        return CanonicalJson.write(line);
    }

    @Override
    public synchronized void close() throws IOException {
        channel.close();
    }
}
