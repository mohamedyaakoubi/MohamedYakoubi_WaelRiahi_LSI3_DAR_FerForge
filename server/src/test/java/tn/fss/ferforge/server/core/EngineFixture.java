package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.score.CommandPayload;
import tn.fss.ferforge.common.score.ScorePayload;
import tn.fss.ferforge.messaging.RankingEvent;

/** A real engine on a temporary folder, with a fake clock, and short ways to set an event up. */
final class EngineFixture implements AutoCloseable {

    static final String ORGANIZER_CODE = "TEST-ORGA-NIZE-RBOO-TSTR-AP42";

    final Path dir;
    final FakeClock clock = new FakeClock();
    final KeyPair serverKeys = Ed25519Keys.generate();
    final KeyPair organizer = Ed25519Keys.generate();
    final List<RankingEvent> published = new CopyOnWriteArrayList<>();
    Consumer<RankingEvent> publisher = published::add;
    Journal journal;
    FeedbackStore feedback;
    DigestBook digestBook;
    Engine engine;
    long seq;

    EngineFixture(Path dir) throws IOException {
        this.dir = dir;
        start();
    }

    void start() throws IOException {
        journal = Journal.open(dir.resolve("journal.jsonl"));
        feedback = FeedbackStore.open(dir.resolve("feedback.jsonl"));
        digestBook = DigestBook.open(dir.resolve("digests.jsonl"));
        engine = new Engine(journal, feedback, digestBook, clock, serverKeys, Codes.hash(ORGANIZER_CODE), publisher);
    }

    void restart() throws IOException {
        close();
        start();
    }

    @Override
    public void close() throws IOException {
        journal.close();
        feedback.close();
        digestBook.close();
    }

    static String pub(KeyPair keys) {
        return Ed25519Keys.encodePublic(keys.getPublic());
    }

    EngineFixture organizer() {
        EnrollResult r = engine.enrollOrganizer(ORGANIZER_CODE, pub(organizer), "test");
        assertTrue(r.accepted(), r.reason());
        return this;
    }

    CommandResult command(String name, Map<String, Object> args) {
        return engine.run(CommandPayload.sign(organizer.getPrivate(), name, args, ++seq));
    }

    static Map<String, Object> criterion(String id, int max, int step) {
        Map<String, Object> c = new LinkedHashMap<>();
        c.put("id", id);
        c.put("label", "Label of " + id);
        c.put("labelFr", "Libellé de " + id);
        c.put("maxTenths", max);
        c.put("stepTenths", step);
        return c;
    }

    /** Two criteria (idea /3, code /2), one bonus box worth 1 point, a deadline point, peer rules. */
    static Map<String, Object> peerGrid() {
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("id", "test-peer");
        g.put("title", "Test peer grid");
        g.put("mode", "peer");
        g.put("criteria", List.of(criterion("idea", 30, 5), criterion("code", 20, 5)));
        g.put("bonus", Map.of("maxTenths", 10, "tenthsPerItem", 10,
                "items", List.of(Map.of("id", "extra", "label", "Extra", "labelFr", "En plus"))));
        g.put("system", List.of(Map.of("id", "deadline", "label", "On time", "labelFr", "À l'heure", "maxTenths", 10)));
        g.put("rules", Map.of("commentWhenExtreme", true, "finalComment", true));
        return g;
    }

    static Map<String, Object> juryGrid() {
        Map<String, Object> g = new LinkedHashMap<>();
        g.put("id", "test-jury");
        g.put("title", "Test jury grid");
        g.put("mode", "jury");
        g.put("criteria", List.of(criterion("innovation", 100, 5), criterion("pitch", 100, 5)));
        g.put("rules", Map.of("commentWhenExtreme", false, "finalComment", false));
        return g;
    }

    /** team-a and team-b submitted on time, team-c late. */
    static List<Map<String, Object>> teams() {
        return List.of(Map.of("id", "team-a", "name", "Team A", "onTime", true),
                Map.of("id", "team-b", "name", "Team B", "onTime", true),
                Map.of("id", "team-c", "name", "Team C", "onTime", false));
    }

    EngineFixture event(Map<String, Object> grid) {
        CommandResult r = command("create-event", Map.of("eventId", "e1", "title", "Test event", "teams", teams(), "grid", grid));
        assertTrue(r.ok(), r.message());
        return this;
    }

    /** Issues one code per judge id (no own team) and returns judge id to code. */
    Map<String, String> issue(String... judgeIds) {
        List<Map<String, Object>> judges = new ArrayList<>();
        for (String id : judgeIds) {
            judges.add(Map.of("judgeId", id));
        }
        CommandResult r = command("issue-codes", Map.of("judges", judges));
        assertTrue(r.ok(), r.message());
        return r.data();
    }

    String issueWithOwnTeam(String judgeId, String ownTeam) {
        CommandResult r = command("issue-codes", Map.of("judges", List.of(Map.of("judgeId", judgeId, "ownTeam", ownTeam))));
        assertTrue(r.ok(), r.message());
        return r.data().get(judgeId);
    }

    KeyPair enroll(String judgeId, String code) {
        KeyPair keys = Ed25519Keys.generate();
        EnrollResult r = engine.enrollJudge(code, pub(keys), "test");
        assertTrue(r.accepted(), r.reason());
        assertEquals(judgeId, r.judgeId());
        return keys;
    }

    KeyPair judge(String judgeId) {
        return enroll(judgeId, issue(judgeId).get(judgeId));
    }

    void openRound(String roundId, int seconds) {
        CommandResult r = command("open-round", Map.of("roundId", roundId, "durationSeconds", seconds));
        assertTrue(r.ok(), r.message());
    }

    /** Marks that are neither 0, full, nor below half, so the peer rules ask for no comment. */
    static Map<String, Integer> middleMarks() {
        return Map.of("idea", 20, "code", 15);
    }

    static Feedback goodWords() {
        return new Feedback(Map.of(), "The live ranking works on every screen we tried.",
                "The README should explain how to start the server.", Map.of());
    }

    SignedScore evaluation(KeyPair judgeKeys, String judgeId, String scoreId, String teamId, Map<String, Integer> marks,
                           Feedback words) {
        var round = engine.roundView();
        return ScorePayload.sign(judgeKeys.getPrivate(), scoreId, round.roundId(), teamId, judgeId, marks, words, round.nonce());
    }

    RankingEvent lastRanking() {
        return published.get(published.size() - 1);
    }

    static RankingEvent.Row row(RankingEvent event, String teamId) {
        return event.rows().stream().filter(r -> r.teamId().equals(teamId)).findFirst().orElseThrow();
    }
}
