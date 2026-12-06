package tn.fss.ferforge.server.core;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.Base64;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.score.CommandPayload;

/** F10 and threat model T44: a record made by an organizer command carries that command, signed. */
class CommandRecordTest {

    @TempDir
    Path dir;

    private EngineFixture f;

    @BeforeEach
    void setUp() throws Exception {
        f = new EngineFixture(dir).organizer().event(EngineFixture.peerGrid());
    }

    @AfterEach
    void tearDown() throws Exception {
        f.close();
    }

    @SuppressWarnings("unchecked")
    private static SignedCommand commandIn(Journal.Entry entry) {
        Map<String, Object> c = (Map<String, Object>) entry.payload().get("command");
        return c == null ? null : new SignedCommand((String) c.get("name"), (String) c.get("argsJson"),
                ((Number) c.get("seq")).longValue(), Base64.getDecoder().decode((String) c.get("signature")));
    }

    private Journal.Entry last(String type) {
        List<Journal.Entry> entries = f.journal.entries();
        for (int i = entries.size() - 1; i >= 0; i--) {
            if (entries.get(i).type().equals(type)) {
                return entries.get(i);
            }
        }
        throw new AssertionError("no " + type + " record");
    }

    @Test
    void eachRecordOfACommandCarriesTheOrganizersSignedCommand() {
        String organizerKey = Ed25519Keys.encodePublic(f.organizer.getPublic());
        f.openRound("R1", 600);
        assertTrue(f.command("extend-round", Map.of("roundId", "R1", "extraSeconds", 60, "reason", "network cut")).ok());
        for (String type : List.of("event-created", "round-opened", "round-extended")) {
            SignedCommand command = commandIn(last(type));
            assertTrue(command != null && CommandPayload.verify(command, organizerKey), type + " carries a verifiable command");
        }
        assertEquals("extend-round", commandIn(last("round-extended")).name());
    }

    @Test
    void aChangedArgumentNoLongerVerifies() {
        f.openRound("R1", 600);
        SignedCommand command = commandIn(last("round-opened"));
        SignedCommand changed = new SignedCommand(command.name(), command.argsJson().replace("600", "6000"), command.seq(),
                command.signature());
        assertFalse(CommandPayload.verify(changed, Ed25519Keys.encodePublic(f.organizer.getPublic())));
    }

    @Test
    void recordsThatNoCommandMadeCarryNone() {
        f.judge("judge-1");
        assertNull(commandIn(last("judge-enrolled")), "a judge enrolls by code, not by an organizer command");
        assertNull(commandIn(last("organizer-enrolled")));
    }

    @Test
    void theRecordIsStillReadAtStartWithTheCommandsInIt() throws Exception {
        f.openRound("R1", 600);
        f.judge("judge-1");
        Map<String, Object> before = f.command("status", Map.of()).data().entrySet().stream()
                .collect(java.util.stream.Collectors.toMap(Map.Entry::getKey, Map.Entry::getValue));
        f.restart();
        assertEquals(before.get("round"), f.command("status", Map.of()).data().get("round"));
        assertEquals(before.get("judgesEnrolled"), f.command("status", Map.of()).data().get("judgesEnrolled"));
    }
}
