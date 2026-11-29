package tn.fss.ferforge.judge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.json.CanonicalJson;
import tn.fss.ferforge.common.security.OwnerOnlyFiles;

/**
 * The judge's outbox (design F5, ADR 0014; threat model T31, T32): each signed evaluation waits
 * here until the server's receipt is verified. One JSON file next to the judge's key, readable only
 * by its owner and replaced in one rename. Once an evaluation is received its marks and words leave
 * the file and the receipt stays, as the judge's proof. One evaluation per team and round, unless
 * the earlier one was refused. Thread-safe: the window and the delivery thread share it.
 */
public final class Outbox {

    /** What happened to an evaluation so far. */
    public enum State { WAITING, RECEIVED, REFUSED, UNVERIFIED }

    /**
     * One evaluation. {@code score} is the signed evaluation while it waits, after a refusal, or
     * when its receipt did not verify; it is null once received. {@code receipt} is set once the
     * server accepted it; {@code tries} counts the sends.
     */
    public record Entry(String scoreId, String roundId, String teamId, State state, SignedScore score, Receipt receipt,
                        String reason, int tries, long createdMillis) {}

    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);

    private final Path file;
    private final Map<String, Entry> entries = new LinkedHashMap<>(); // by score id, oldest first
    private final String problem;

    private Outbox(Path file, String problem) {
        this.file = file;
        this.problem = problem;
    }

    /** Opens the outbox file, or starts an empty outbox. A damaged file is kept aside under a dated name. */
    public static Outbox open(Path file) throws IOException {
        if (!Files.exists(file)) {
            return new Outbox(file, "");
        }
        Outbox outbox = new Outbox(file, "");
        try {
            outbox.load(Files.readString(file, StandardCharsets.UTF_8));
            return outbox;
        } catch (RuntimeException damaged) {
            Path aside = file.resolveSibling(file.getFileName() + ".damaged-" + STAMP.format(Instant.now()));
            Files.move(file, aside);
            return new Outbox(file, "the outbox file was damaged; it was kept as " + aside.getFileName()
                    + " and a new outbox was started");
        }
    }

    /** Empty, or what went wrong when the file was opened. */
    public String problem() {
        return problem;
    }

    /** Keeps a newly signed evaluation, unless one for that team and round already waits or was received. */
    public synchronized void add(SignedScore score, long createdMillis) throws IOException {
        Optional<Entry> earlier = latest(score.roundId(), score.teamId());
        if (earlier.isPresent() && earlier.get().state() != State.REFUSED) {
            throw new IllegalStateException("an evaluation of " + score.teamId() + " in round " + score.roundId()
                    + (earlier.get().state() == State.WAITING ? " is already waiting" : " was already received"));
        }
        Entry entry = new Entry(score.scoreId(), score.roundId(), score.teamId(), State.WAITING, score, null, "", 0,
                createdMillis);
        entries.put(entry.scoreId(), entry);
        save();
    }

    public synchronized List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    public synchronized List<Entry> waiting() {
        return entries.values().stream().filter(e -> e.state() == State.WAITING).toList();
    }

    /** The most recent evaluation of a team in a round, if any. */
    public synchronized Optional<Entry> latest(String roundId, String teamId) {
        Entry found = null;
        for (Entry e : entries.values()) {
            if (e.roundId().equals(roundId) && e.teamId().equals(teamId)) {
                found = e;
            }
        }
        return Optional.ofNullable(found);
    }

    public synchronized void tried(String scoreId) throws IOException {
        Entry e = get(scoreId);
        replace(new Entry(e.scoreId(), e.roundId(), e.teamId(), e.state(), e.score(), e.receipt(), e.reason(), e.tries() + 1,
                e.createdMillis()));
    }

    /** The receipt verified: the evaluation's marks and words leave the file, the receipt stays. */
    public synchronized void received(String scoreId, Receipt receipt) throws IOException {
        Entry e = get(scoreId);
        replace(new Entry(e.scoreId(), e.roundId(), e.teamId(), State.RECEIVED, null, receipt, "", e.tries(), e.createdMillis()));
    }

    public synchronized void refused(String scoreId, String reason) throws IOException {
        Entry e = get(scoreId);
        replace(new Entry(e.scoreId(), e.roundId(), e.teamId(), State.REFUSED, e.score(), null, reason, e.tries(),
                e.createdMillis()));
    }

    /** The server said "accepted", but its receipt does not verify: never counted as received (T33). */
    public synchronized void unverified(String scoreId, Receipt receipt, String why) throws IOException {
        Entry e = get(scoreId);
        replace(new Entry(e.scoreId(), e.roundId(), e.teamId(), State.UNVERIFIED, e.score(), receipt, why, e.tries(),
                e.createdMillis()));
    }

    private Entry get(String scoreId) {
        Entry e = entries.get(scoreId);
        if (e == null) {
            throw new IllegalArgumentException("no evaluation " + scoreId + " in the outbox");
        }
        return e;
    }

    private void replace(Entry entry) throws IOException {
        entries.put(entry.scoreId(), entry);
        save();
    }

    // ------------------------------------------------------------------ the file

    private void save() throws IOException {
        List<Map<String, Object>> list = new ArrayList<>();
        for (Entry e : entries.values()) {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("scoreId", e.scoreId());
            m.put("roundId", e.roundId());
            m.put("teamId", e.teamId());
            m.put("state", e.state().name());
            m.put("reason", e.reason());
            m.put("tries", e.tries());
            m.put("createdMillis", e.createdMillis());
            if (e.score() != null) {
                m.put("score", scoreToMap(e.score()));
            }
            if (e.receipt() != null) {
                m.put("receipt", receiptToMap(e.receipt()));
            }
            list.add(m);
        }
        OwnerOnlyFiles.write(file, CanonicalJson.write(Map.of("version", 1, "entries", list)).getBytes(StandardCharsets.UTF_8));
    }

    @SuppressWarnings("unchecked")
    private void load(String text) {
        Map<String, Object> root = CanonicalJson.read(text);
        for (Map<String, Object> m : (List<Map<String, Object>>) root.get("entries")) {
            Entry e = new Entry((String) m.get("scoreId"), (String) m.get("roundId"), (String) m.get("teamId"),
                    State.valueOf((String) m.get("state")),
                    m.containsKey("score") ? scoreFromMap((Map<String, Object>) m.get("score")) : null,
                    m.containsKey("receipt") ? receiptFromMap((Map<String, Object>) m.get("receipt")) : null,
                    (String) m.get("reason"), ((Number) m.get("tries")).intValue(), ((Number) m.get("createdMillis")).longValue());
            if (e.scoreId() == null || e.roundId() == null || e.teamId() == null || e.reason() == null
                    || (e.state() != State.RECEIVED && e.score() == null)) {
                throw new IllegalArgumentException("an entry of the outbox is incomplete");
            }
            entries.put(e.scoreId(), e);
        }
    }

    private static Map<String, Object> scoreToMap(SignedScore s) {
        Feedback f = s.feedback();
        return Map.of("scoreId", s.scoreId(), "roundId", s.roundId(), "teamId", s.teamId(), "judgeId", s.judgeId(),
                "marks", s.marks(), "nonce", s.nonce(), "signature", Base64.getEncoder().encodeToString(s.signature()),
                "feedback", Map.of("comments", f.comments(), "works", f.works(), "improve", f.improve(), "bonus", f.bonus()));
    }

    @SuppressWarnings("unchecked")
    private static SignedScore scoreFromMap(Map<String, Object> m) {
        Map<String, Integer> marks = new LinkedHashMap<>();
        ((Map<String, Object>) m.get("marks")).forEach((id, mark) -> marks.put(id, ((Number) mark).intValue()));
        Map<String, Object> f = (Map<String, Object>) m.get("feedback");
        Feedback words = new Feedback((Map<String, String>) f.get("comments"), (String) f.get("works"), (String) f.get("improve"),
                (Map<String, String>) f.get("bonus"));
        return new SignedScore((String) m.get("scoreId"), (String) m.get("roundId"), (String) m.get("teamId"),
                (String) m.get("judgeId"), marks, words, (String) m.get("nonce"),
                Base64.getDecoder().decode((String) m.get("signature")));
    }

    private static Map<String, Object> receiptToMap(Receipt r) {
        return Map.of("scoreId", r.scoreId(), "accepted", r.accepted(), "reason", r.reason(), "position", r.position(),
                "recordHash", r.recordHash(), "serverReceivedMillis", r.serverReceivedMillis(),
                "serverSignature", Base64.getEncoder().encodeToString(r.serverSignature()));
    }

    private static Receipt receiptFromMap(Map<String, Object> m) {
        return new Receipt((String) m.get("scoreId"), Boolean.TRUE.equals(m.get("accepted")), (String) m.get("reason"),
                ((Number) m.get("position")).longValue(), (String) m.get("recordHash"),
                ((Number) m.get("serverReceivedMillis")).longValue(), Base64.getDecoder().decode((String) m.get("serverSignature")));
    }
}
