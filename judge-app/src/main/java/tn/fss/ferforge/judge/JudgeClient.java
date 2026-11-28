package tn.fss.ferforge.judge;

import java.util.Hashtable;
import java.util.Map;
import java.util.UUID;
import javax.naming.Context;
import javax.naming.InitialContext;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.score.ScorePayload;

/** Talks to the score server: JNDI lookup, enrollment, signed evaluations, receipt checks (design F18). */
public final class JudgeClient {

    /** The outcome of one send, with the time the call took (for the delay measurements of N1). */
    public record SendResult(Receipt receipt, boolean receiptVerified, long roundTripMillis) {}

    private final ScoreService service;
    private final ClientIdentity identity;

    private JudgeClient(ScoreService service, ClientIdentity identity) {
        this.service = service;
        this.identity = identity;
    }

    /** Looks the service up through JNDI over the RMI registry, as in the course's TP5. */
    public static JudgeClient connect(String host, int registryPort, ClientIdentity identity) throws Exception {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.rmi.registry.RegistryContextFactory");
        env.put(Context.PROVIDER_URL, "rmi://" + host + ":" + registryPort);
        Context context = new InitialContext(env);
        try {
            return new JudgeClient((ScoreService) context.lookup(ScoreService.JNDI_NAME), identity);
        } finally {
            context.close();
        }
    }

    /** Binds this laptop's public key to the judge id behind the one-time code; no name is sent. */
    public EnrollResult enroll(String code) throws Exception {
        EnrollResult result = service.enroll(code, identity.publicKeyBase64());
        if (result.accepted()) {
            identity.rememberId(result.judgeId());
        }
        return result;
    }

    public RoundView round() throws Exception {
        return service.currentRound();
    }

    /** Signs and sends one evaluation for the current round; the receipt is checked against the server key. */
    public SendResult send(String teamId, Map<String, Integer> marks, Feedback words) throws Exception {
        String judgeId = identity.id().orElseThrow(() -> new IllegalStateException("enroll first"));
        RoundView round = service.currentRound();
        SignedScore score = ScorePayload.sign(identity.privateKey(), UUID.randomUUID().toString(), round.roundId(), teamId,
                judgeId, marks, words, round.nonce());
        long start = System.nanoTime();
        Receipt receipt = service.submit(score);
        long millis = (System.nanoTime() - start) / 1_000_000L;
        return new SendResult(receipt, receiptIsGenuine(receipt, round.serverPublicKey()), millis);
    }

    /** True only for an accepted receipt whose server signature matches its position and record. */
    public static boolean receiptIsGenuine(Receipt receipt, String serverPublicKey) {
        return receipt.accepted() && Ed25519Keys.verify(serverPublicKey,
                Receipt.signedBytes(receipt.scoreId(), receipt.position(), receipt.recordHash()), receipt.serverSignature());
    }
}
