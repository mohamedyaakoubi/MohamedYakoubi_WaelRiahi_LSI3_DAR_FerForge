package tn.fss.ferforge.server.offsite;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.record.RecordChain;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.server.core.FeedbackStore;

/**
 * Rebuilds an event's files from the off-site copy (design N7; threat model T48). Everything is
 * checked before anything is written: the whole chain, and the words of every score against the
 * fingerprint its judge signed. The files go into an empty folder only, written whole and then
 * renamed, so a failed restore leaves no record behind and an existing one is never overwritten.
 */
public final class Restore {

    /** What was restored. */
    public record Result(int records, String head, int comments) {
        public String describe() {
            return "restored " + records + " records (head " + head + ") and the words of " + comments + " scores";
        }
    }

    private Restore() {}

    public static Result into(Path folder, List<String> recordLines, List<String> commentLines) throws IOException {
        Path journal = folder.resolve("journal.jsonl");
        Path feedback = folder.resolve("feedback.jsonl");
        if (Files.exists(journal) || Files.exists(feedback)) {
            throw new IllegalStateException("the folder already holds a record: restore into an empty folder");
        }
        List<RecordChain.Link> links = RecordChain.verify(recordLines);
        Map<String, String> signed = new LinkedHashMap<>();
        for (RecordChain.Link link : links) {
            if ("score".equals(link.type())) {
                signed.put((String) link.payload().get("scoreId"), (String) link.payload().get("feedbackHash"));
            }
        }
        Set<String> restored = new HashSet<>();
        StringBuilder comments = new StringBuilder();
        for (String line : commentLines) {
            String scoreId = scoreIdOf(line);
            String expected = signed.get(scoreId);
            if (expected == null) {
                throw new IllegalStateException("the words of " + scoreId + " belong to no score in the record");
            }
            if (!expected.equals(ScorePayload.feedbackHash(wordsOf(line)))) {
                throw new IllegalStateException("the words of " + scoreId + " do not match the fingerprint in the record");
            }
            restored.add(scoreId);
            comments.append(FeedbackStore.line(scoreId, wordsOf(line))).append('\n');
        }
        for (String scoreId : signed.keySet()) {
            if (!restored.contains(scoreId)) {
                throw new IllegalStateException("the words of " + scoreId + " are missing from the copy");
            }
        }
        StringBuilder records = new StringBuilder();
        links.forEach(link -> records.append(RecordChain.line(link)).append('\n'));
        Files.createDirectories(folder);
        writeWhole(feedback, comments.toString());
        writeWhole(journal, records.toString());
        String head = links.isEmpty() ? RecordChain.GENESIS : links.get(links.size() - 1).hash();
        return new Result(links.size(), head, restored.size());
    }

    private static String scoreIdOf(String line) {
        try {
            return (String) CanonicalJson.read(line).get("scoreId");
        } catch (RuntimeException e) {
            throw new IllegalStateException("a line of words cannot be read");
        }
    }

    @SuppressWarnings("unchecked")
    private static Feedback wordsOf(String line) {
        Map<String, Object> m = CanonicalJson.read(line);
        return new Feedback((Map<String, String>) m.get("comments"), (String) m.get("works"), (String) m.get("improve"),
                (Map<String, String>) m.get("bonus"));
    }

    private static void writeWhole(Path file, String text) throws IOException {
        Path temp = file.resolveSibling(file.getFileName() + ".restoring");
        Files.writeString(temp, text, StandardCharsets.UTF_8);
        Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE);
    }
}
