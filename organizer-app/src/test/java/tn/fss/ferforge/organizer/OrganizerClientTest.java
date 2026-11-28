package tn.fss.ferforge.organizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.score.CommandPayload;

/** Threat model T15 and T24: every command is signed, and its number is new and kept before sending. */
class OrganizerClientTest {

    @TempDir
    Path dir;

    /** Records what the server would receive. */
    static final class Recorder implements OrganizerService {
        final List<SignedCommand> received = new ArrayList<>();

        @Override
        public EnrollResult enrollOrganizer(String code, String key) {
            return new EnrollResult(true, "organizer", "");
        }

        @Override
        public CommandResult run(SignedCommand command) {
            received.add(command);
            return CommandResult.done("ok", Map.of());
        }
    }

    @Test
    void theNextNumberIsAboveTheLastAndNeverBelowTheClock() {
        assertEquals(1_000, OrganizerClient.nextSeq(5, 1_000));
        assertEquals(2_001, OrganizerClient.nextSeq(2_000, 1_000)); // the clock went back: still above the last
    }

    @Test
    void eachCommandIsSignedWithANewNumberKeptNextToTheKey() throws Exception {
        Path file = dir.resolve("organizer.properties");
        ClientIdentity identity = ClientIdentity.loadOrCreate(file);
        Recorder server = new Recorder();
        OrganizerClient client = new OrganizerClient(server, identity);
        client.command("status", Map.of());
        client.command("close-round", Map.of("roundId", "R1"));
        SignedCommand first = server.received.get(0);
        SignedCommand second = server.received.get(1);
        assertTrue(second.seq() > first.seq());
        assertTrue(CommandPayload.verify(second, identity.publicKeyBase64()));
        assertEquals(String.valueOf(second.seq()), ClientIdentity.loadOrCreate(file).value("lastSeq").orElseThrow());
    }
}
