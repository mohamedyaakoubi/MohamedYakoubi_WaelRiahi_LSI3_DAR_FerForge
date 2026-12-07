package tn.fss.ferforge.judge;

import java.rmi.ConnectException;
import java.rmi.RemoteException;
import java.security.KeyPair;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.dto.TeamView;
import tn.fss.ferforge.common.rmi.ScoreService;

/**
 * A score server in memory for the judge app's tests: it signs receipts with its own key, answers
 * a resent evaluation with its first receipt, and can fail on purpose (a cut network, a restart).
 */
final class FakeScoreService implements ScoreService {

    final KeyPair keys;
    final List<String> submitted = new ArrayList<>();
    final Map<String, Receipt> receipts = new HashMap<>();
    RoundView round;
    int failuresLeft;
    RemoteException failure = new ConnectException("the network is down");
    String refusal; // when set, every evaluation is refused with this reason
    boolean forgeReceipts; // when set, receipts are signed with another key

    FakeScoreService() {
        this(Ed25519Keys.generate());
    }

    /** A server with this key: a restarted server keeps its key file. */
    FakeScoreService(KeyPair keys) {
        this.keys = keys;
        round = new RoundView("R1", List.of(new TeamView("team-a", "Team A"), new TeamView("team-b", "Team B")), true, 600_000,
                "nonce-1", key(), null);
    }

    String key() {
        return Ed25519Keys.encodePublic(keys.getPublic());
    }

    private void maybeFail() throws RemoteException {
        if (failuresLeft > 0) {
            failuresLeft--;
            throw failure;
        }
    }

    int roundCalls;

    @Override
    public RoundView currentRound(String space) throws RemoteException {
        maybeFail();
        roundCalls++;
        return round;
    }

    @Override
    public EnrollResult enroll(String code, String publicKey) throws RemoteException {
        maybeFail();
        return "GOOD-CODE".equals(code) ? new EnrollResult(true, "judge-1", "") : new EnrollResult(false, "", "unknown or used code");
    }

    @Override
    public Receipt submit(String space, SignedScore score) throws RemoteException {
        maybeFail();
        onSubmit.run();
        submitted.add(score.scoreId());
        if (refusal != null) {
            return Receipt.rejected(score.scoreId(), refusal);
        }
        Receipt receipt = receipts.computeIfAbsent(score.scoreId(), id -> {
            long position = receipts.size();
            String hash = "hash-" + position;
            KeyPair signer = forgeReceipts ? Ed25519Keys.generate() : keys;
            return new Receipt(id, true, "", position, hash, 1_000, Ed25519Keys.sign(signer.getPrivate(),
                    Receipt.signedBytes(id, position, hash)));
        });
        if (lostAnswersLeft > 0) { // recorded, but the answer never reaches the judge
            lostAnswersLeft--;
            throw failure;
        }
        return receipt;
    }

    int lostAnswersLeft;
    Runnable onSubmit = () -> { }; // for example, time passing during the call
}
