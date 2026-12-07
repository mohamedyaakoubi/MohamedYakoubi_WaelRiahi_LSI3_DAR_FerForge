package tn.fss.ferforge.organizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadLocalRandom;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.SignedCommand;
import tn.fss.ferforge.common.rmi.OrganizerService;
import tn.fss.ferforge.common.score.CommandPayload;

/**
 * Threat model T15 and T24: every command is signed, and its number is new and kept before sending,
 * also when several threads send at once (the console refreshes while the organizer clicks).
 */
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
        public CommandResult run(String space, SignedCommand command) {
            received.add(command);
            return CommandResult.done("ok", Map.of());
        }
    }

    /** Accepts a command only when its number is above the last one accepted, as the server does. */
    static final class StrictServer implements OrganizerService {
        private long last;
        private int refused;

        @Override
        public EnrollResult enrollOrganizer(String code, String key) {
            return new EnrollResult(true, "organizer", "");
        }

        @Override
        public CommandResult run(String space, SignedCommand command) {
            try {
                Thread.sleep(0, ThreadLocalRandom.current().nextInt(300_000)); // the network: calls can overtake each other
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            synchronized (this) {
                if (command.seq() <= last) {
                    refused++;
                    return CommandResult.refused("old command number");
                }
                last = command.seq();
                return CommandResult.done("ok", Map.of());
            }
        }
    }

    @Test
    void commandsFromSeveralThreadsAreAllAccepted() throws Exception {
        ClientIdentity identity = ClientIdentity.loadOrCreate(dir.resolve("organizer.properties"));
        StrictServer server = new StrictServer();
        OrganizerClient client = new OrganizerClient(server, identity);
        ExecutorService threads = Executors.newFixedThreadPool(8);
        List<Future<CommandResult>> results = new ArrayList<>();
        for (int i = 0; i < 200; i++) {
            String name = i % 2 == 0 ? "status" : "progress";
            results.add(threads.submit(() -> client.command(name, Map.of())));
        }
        threads.shutdown();
        assertTrue(threads.awaitTermination(60, TimeUnit.SECONDS));
        for (Future<CommandResult> result : results) {
            assertTrue(result.get().ok(), result.get().message()); // a file error would surface here as an exception
        }
        assertEquals(0, server.refused);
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
