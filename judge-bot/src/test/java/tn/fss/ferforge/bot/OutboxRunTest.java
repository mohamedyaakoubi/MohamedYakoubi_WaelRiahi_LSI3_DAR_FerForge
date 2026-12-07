package tn.fss.ferforge.bot;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.rmi.ConnectException;
import java.rmi.RemoteException;
import java.security.KeyPair;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Grid;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.grid.Grids;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.judge.Delivery;
import tn.fss.ferforge.judge.JudgeClient;
import tn.fss.ferforge.judge.Outbox;

/** F5, F20 and N7: evaluations made while the server is down leave later, and each counts once. */
class OutboxRunTest {

    @TempDir
    Path dir;

    /** A server in memory: signs receipts, refuses the bot's own team, and is down for the first sends. */
    static final class Server implements ScoreService {
        final KeyPair keys = Ed25519Keys.generate();
        final Map<String, Receipt> receipts = new HashMap<>();
        final RoundView round;
        int downFor;

        Server(Grid grid) {
            round = new RoundView("R1", List.of(new TeamView("team-a", "Team A"), new TeamView("team-b", "Team B"),
                    new TeamView("team-c", "Team C")), true, 600_000, "nonce", Ed25519Keys.encodePublic(keys.getPublic()), grid);
        }

        @Override
        public RoundView currentRound(String space) {
            return round;
        }

        @Override
        public EnrollResult enroll(String code, String publicKey) {
            return new EnrollResult(true, "rev-3", "");
        }

        @Override
        public Receipt submit(String space, SignedScore score) throws RemoteException {
            if (downFor > 0) {
                downFor--;
                throw new ConnectException("the server is restarting");
            }
            if (score.teamId().equals("team-c")) {
                return Receipt.rejected(score.scoreId(), "conflict of interest: a judge never evaluates their own team");
            }
            return receipts.computeIfAbsent(score.scoreId(), id -> {
                long position = receipts.size();
                return new Receipt(id, true, "", position, "h" + position, 1,
                        Ed25519Keys.sign(keys.getPrivate(), Receipt.signedBytes(id, position, "h" + position)));
            });
        }
    }

    @Test
    void evaluationsMadeWhileTheServerIsDownLeaveLaterAndCountOnce() throws Exception {
        Server server = new Server(Grids.parse(Files.readString(Path.of("..", "grids", "peer-review-dar-2026.json"))));
        server.downFor = 3;
        JudgeClient client = JudgeClient.over(server, ClientIdentity.inMemory());
        client.enroll("CODE");
        Outbox outbox = Outbox.open(dir.resolve("judge-bot-outbox.json"));
        Delivery delivery = new Delivery(outbox, server, () -> server, client::pinnedServerKey, () -> 0.0);
        OutboxRun run = new OutboxRun(client, outbox, delivery, new Random(7), millis -> { });
        List<String> lines = run.run(server.round, 10, 0, 30_000);
        assertTrue(run.allReceived());
        assertEquals(2, server.receipts.size(), "two evaluations on the server, each once");
        assertTrue(lines.get(lines.size() - 1).startsWith("received 2 of 3 (1 refused as own team), most tries 4"),
                lines.get(lines.size() - 1));
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("team-c ") && l.contains("refused: conflict of interest")));
    }

    @Test
    void anEvaluationStillWaitingWhenThePatienceEndsIsReported() throws Exception {
        Server server = new Server(Grids.parse(Files.readString(Path.of("..", "grids", "peer-review-dar-2026.json"))));
        server.downFor = Integer.MAX_VALUE;
        JudgeClient client = JudgeClient.over(server, ClientIdentity.inMemory());
        client.enroll("CODE");
        Outbox outbox = Outbox.open(dir.resolve("judge-bot-outbox.json"));
        Delivery delivery = new Delivery(outbox, server, () -> server, client::pinnedServerKey, () -> 0.0);
        OutboxRun run = new OutboxRun(client, outbox, delivery, new Random(7), millis -> { });
        List<String> lines = run.run(server.round, 1, 0, 0);
        assertFalse(run.allReceived());
        assertTrue(lines.stream().anyMatch(l -> l.startsWith("team-a ") && l.contains("no answer") && l.contains("waiting")));
    }
}
