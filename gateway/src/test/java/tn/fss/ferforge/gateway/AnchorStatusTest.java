package tn.fss.ferforge.gateway;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.Map;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.audit.MirrorNode;
import tn.fss.ferforge.common.record.Anchor;

/** The ledger's word on the record (design F11, F16), with a mirror node in memory. */
class AnchorStatusTest {

    @TempDir
    Path dir;

    private final RecordFixture f = new RecordFixture();
    private Anchor anchor;
    private boolean down;
    private boolean recordGrowsMeanwhile;
    private AnchorStatus status;

    @BeforeEach
    void aRecordOfTwo() throws Exception {
        f.reviewer("rev-1", "team-01");
        write();
        RecordView view = new RecordView(dir.resolve("journal.jsonl"), dir.resolve("feedback.jsonl"), () -> 1);
        anchor = new Anchor("demo", 1, view.snapshot().links().get(1).hash());
        status = new AnchorStatus(new MirrorNode(this::answer), new GatewayConfig.AnchorSource("0.0.7", "demo"), view);
    }

    private String answer(String path) throws Exception {
        if (down) {
            throw new IOException("no answer");
        }
        if (!path.contains("/messages")) {
            return "{\"admin_key\":null,\"submit_key\":{\"key\":\"x\"},\"deleted\":false}";
        }
        if (recordGrowsMeanwhile) {
            f.reviewer("rev-2", "team-02");
            write();
            anchor = new Anchor("demo", 3, f.snapshot().links().get(3).hash());
        }
        String message = Base64.getEncoder().encodeToString(anchor.toMessage());
        return "{\"messages\":[{\"sequence_number\":1,\"consensus_timestamp\":\"17.5\",\"message\":\"" + message + "\"}],\"links\":{}}";
    }

    private void write() throws Exception {
        Files.writeString(dir.resolve("journal.jsonl"), RecordFixture.text(f.record));
    }

    private Object stateAfterRefresh() {
        status.refresh();
        return status.current().get("state");
    }

    @Test
    void anAnchorThatMatchesIsOkWithItsPositionAndTime() {
        assertEquals(Map.of("state", "waiting", "topic", "0.0.7"), status.current());
        assertEquals("ok", stateAfterRefresh());
        assertEquals(Map.of("state", "ok", "topic", "0.0.7", "checked", 1, "lastPosition", 1L, "lastAt", "17.5", "problems", 0),
                status.current());
    }

    @Test
    void anAnchorWithAnotherFingerprintIsAProblem() {
        anchor = new Anchor("demo", 1, "0".repeat(64));
        assertEquals("problem", stateAfterRefresh());
        assertEquals(1, status.current().get("problems"));
    }

    @Test
    void noAnchorForThisEventIsSaidAsSuch() {
        anchor = new Anchor("other", 1, anchor.head());
        assertEquals("none", stateAfterRefresh());
    }

    @Test
    void anOldOkIsNeverShownWhenTheMirrorNodeIsDown() {
        assertEquals("ok", stateAfterRefresh());
        down = true;
        status.refresh();
        assertEquals(Map.of("state", "unreachable", "topic", "0.0.7"), status.current());
        assertEquals(Map.of("state", "off"), AnchorStatus.off());
    }

    @Test
    void aRecordAnchoredWhileTheLedgerIsReadIsNoFalseAlarm() {
        recordGrowsMeanwhile = true;
        assertEquals("ok", stateAfterRefresh());
        assertEquals(3L, status.current().get("lastPosition"));
    }
}
