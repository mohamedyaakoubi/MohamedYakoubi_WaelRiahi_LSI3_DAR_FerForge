package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.json.CanonicalJson;

/**
 * Spaces (tenants) on the public page: every path names its space with {@code ?space=<id>}; a space
 * opens only if its folder holds a record; each space shows its own record and audit, and an
 * enrollment answers with the space the code belongs to.
 */
class GatewaySpacesTest {

    private static final String PAGE = "https://page.example";

    @TempDir
    Path dir;

    private final long now = 1_000_000_000L;
    private final FakeScoreService service = new FakeScoreService();
    private GatewayApi api;

    private RecordView view(Path folder) {
        return new RecordView(folder.resolve("journal.jsonl"), folder.resolve("feedback.jsonl"), () -> now);
    }

    @BeforeEach
    void twoSpaces() throws Exception {
        RecordFixture main = new RecordFixture();
        main.reviewer("rev-1", "team-01");
        Files.writeString(dir.resolve("journal.jsonl"), RecordFixture.text(main.record));
        Files.writeString(dir.resolve("feedback.jsonl"), "");
        Path dar = Files.createDirectories(dir.resolve("spaces").resolve("dar"));
        RecordFixture other = new RecordFixture();
        other.reviewer("rev-1", "team-02");
        other.reviewer("rev-2", "team-01");
        other.score("s1", "rev-2", "R1", "team-02", "words");
        Files.writeString(dar.resolve("journal.jsonl"), RecordFixture.text(other.record));
        Files.writeString(dar.resolve("feedback.jsonl"), RecordFixture.text(other.comments));
        GatewaySpaces spaces = new GatewaySpaces(new GatewaySpaces.Space("main", new RankingFeed(), view(dir), () -> Map.of("state", "off"), null),
                Optional.of(dir.resolve("spaces")),
                id -> new GatewaySpaces.Space(id, new RankingFeed(), view(dir.resolve("spaces").resolve(id)), () -> Map.of("state", "off"), null));
        api = new GatewayApi(spaces, new ServerLink(() -> service, Duration.ofSeconds(20), () -> now), Cors.parse(PAGE), () -> now);
    }

    private GatewayApi.Answer get(String path, Map<String, List<String>> query) {
        return api.handle(new GatewayApi.Request("GET", path, query, PAGE, null, null, new byte[0], "1.1.1.1"));
    }

    private static Map<String, Object> json(GatewayApi.Answer a) {
        return CanonicalJson.read(a.json());
    }

    @Test
    void eachSpaceShowsItsOwnRecord() {
        assertEquals(2, ((Number) json(get("/api/record", Map.of())).get("total")).intValue(), "the main space: one reviewer");
        assertEquals(5, ((Number) json(get("/api/record", Map.of("space", List.of("dar")))).get("total")).intValue());
        assertEquals(1, ((Number) json(get("/api/audit", Map.of("space", List.of("dar")))).get("scores")).intValue());
        assertEquals(0, ((Number) json(get("/api/audit", Map.of())).get("scores")).intValue(), "nothing of dar shows in main");
    }

    @Test
    void aSpaceWithoutARecordOrABadIdIsRefused() {
        assertEquals(404, get("/api/ranking", Map.of("space", List.of("nowhere"))).status());
        assertEquals(400, get("/api/ranking", Map.of("space", List.of("../etc"))).status());
        assertEquals(400, get("/api/ranking", Map.of("space", List.of("dar", "main"))).status());
    }

    @Test
    void anEnrollmentNamesItsSpaceAndReadsTheOwnTeamThere() {
        service.enrollment = new EnrollResult(true, "rev-1", "", "dar");
        GatewayApi.Answer a = api.handle(new GatewayApi.Request("POST", "/api/enroll", Map.of(), PAGE, "application/json", "POST",
                CanonicalJson.bytes(Map.of("code", "ABCD", "publicKey", Ed25519Keys.encodePublic(Ed25519Keys.generate().getPublic()))),
                "1.1.1.1"));
        Map<String, Object> out = json(a);
        assertEquals("dar", out.get("spaceId"));
        assertEquals("team-02", out.get("ownTeam"), "rev-1 of dar, not rev-1 of main");
        assertTrue((Boolean) out.get("accepted"));
    }
}
