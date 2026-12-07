package tn.fss.ferforge.judge;

import java.util.Hashtable;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.LongSupplier;
import javax.naming.Context;
import javax.naming.InitialContext;
import javax.naming.NamingException;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.crypto.Ed25519Keys;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.dto.Feedback;
import tn.fss.ferforge.common.dto.Receipt;
import tn.fss.ferforge.common.dto.RoundView;
import tn.fss.ferforge.common.dto.SignedScore;
import tn.fss.ferforge.common.rmi.AiService;
import tn.fss.ferforge.common.rmi.ScoreService;
import tn.fss.ferforge.common.score.ScorePayload;

/**
 * Talks to the score server (design F18): JNDI lookup, enrollment, signed evaluations, receipt
 * checks. The server's key is pinned at enrollment, and a round or a receipt signed with another
 * key is refused (threat model T33). The round view is kept between sends and fetched again when
 * the server says the round changed, so a send is one call to the server.
 */
public final class JudgeClient {

    /** The outcome of one send, with the time the call took (for the delay measurements of N1). */
    public record SendResult(Receipt receipt, boolean receiptVerified, long roundTripMillis) {}

    /** The server's key differs from the one pinned at enrollment (threat model T33). */
    public static final class ServerKeyChanged extends IllegalStateException {
        ServerKeyChanged() {
            super("the server's key changed since you enrolled; ask the organizer before you send anything");
        }
    }

    /** Where the pinned server key is kept, next to the judge's own key. */
    static final String SERVER_KEY = "serverKey";

    /** Refusals that mean the round changed under the app: the round view is fetched again. */
    static final Set<String> ROUND_CHANGED = Set.of("no round open", "round closed", "wrong round", "wrong round nonce");

    private final ScoreService service;
    private final ClientIdentity identity;
    private final LongSupplier nanoTime;
    private RoundView round;
    private long roundFetchedNanos;

    JudgeClient(ScoreService service, ClientIdentity identity, LongSupplier nanoTime) {
        this.service = service;
        this.identity = identity;
        this.nanoTime = nanoTime;
    }

    public static JudgeClient connect(String host, int registryPort, ClientIdentity identity) throws NamingException {
        return over(lookUp(host, registryPort), identity);
    }

    /** A client over a service already in hand (the bot's tests use a service in memory). */
    public static JudgeClient over(ScoreService service, ClientIdentity identity) {
        return new JudgeClient(service, identity, System::nanoTime);
    }

    /** Looks the service up through JNDI over the RMI registry, as in the course's TP5. */
    public static ScoreService lookUp(String host, int registryPort) throws NamingException {
        return (ScoreService) lookUp(host, registryPort, ScoreService.JNDI_NAME);
    }

    /** The optional AI helper, found the same way. */
    static AiService lookUpAi(String host, int registryPort) throws NamingException {
        return (AiService) lookUp(host, registryPort, AiService.JNDI_NAME);
    }

    private static Object lookUp(String host, int registryPort, String name) throws NamingException {
        Hashtable<String, String> env = new Hashtable<>();
        env.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.rmi.registry.RegistryContextFactory");
        env.put(Context.PROVIDER_URL, "rmi://" + host + ":" + registryPort);
        Context context = new InitialContext(env);
        try {
            return context.lookup(name);
        } finally {
            context.close();
        }
    }

    /** Binds this laptop's public key to the judge id behind the one-time code, and pins the server's key. */
    public synchronized EnrollResult enroll(String code) throws Exception {
        EnrollResult result = service.enroll(code, identity.publicKeyBase64());
        if (result.accepted()) {
            identity.rememberId(result.judgeId());
            identity.rememberSpace(result.spaceId()); // every later call names the space the code belonged to
            RoundView view = service.currentRound(identity.spaceId());
            identity.remember(SERVER_KEY, view.serverPublicKey());
            round = view;
            roundFetchedNanos = nanoTime.getAsLong();
        }
        return result;
    }

    /** Fetches the round view again; a view from a key other than the pinned one is refused. */
    public synchronized RoundView refreshRound() throws Exception {
        RoundView view = service.currentRound(identity.spaceId());
        String pinned = identity.value(SERVER_KEY).orElse(null);
        if (pinned == null) {
            identity.remember(SERVER_KEY, view.serverPublicKey()); // enrolled before keys were pinned
        } else if (!pinned.equals(view.serverPublicKey())) {
            throw new ServerKeyChanged();
        }
        round = view;
        roundFetchedNanos = nanoTime.getAsLong();
        return view;
    }

    /** The round view kept from the last fetch, fetched now if there is none yet. */
    public synchronized RoundView round() throws Exception {
        return round != null ? round : refreshRound();
    }

    /** Time left in the round: the server's figure, counted down on this laptop's monotonic clock (T7). */
    public synchronized long remainingMillis() {
        if (round == null || !round.open()) {
            return 0;
        }
        return Math.max(0, round.remainingMillis() - (nanoTime.getAsLong() - roundFetchedNanos) / 1_000_000L);
    }

    /** Signs an evaluation for the current round. Nothing is sent: the outbox does that (ADR 0014). */
    public synchronized SignedScore sign(String teamId, Map<String, Integer> marks, Feedback words) throws Exception {
        String judgeId = identity.id().orElseThrow(() -> new IllegalStateException("enroll first"));
        RoundView view = round();
        return ScorePayload.sign(identity.privateKey(), UUID.randomUUID().toString(), view.roundId(), teamId, judgeId, marks,
                words, view.nonce());
    }

    /** Signs and sends at once, for the bot: one call to the server per evaluation. */
    public SendResult send(String teamId, Map<String, Integer> marks, Feedback words) throws Exception {
        SignedScore score = sign(teamId, marks, words);
        long start = nanoTime.getAsLong();
        Receipt receipt = service.submit(identity.spaceId(), score);
        long millis = (nanoTime.getAsLong() - start) / 1_000_000L;
        if (!receipt.accepted() && ROUND_CHANGED.contains(receipt.reason())) {
            refreshRound();
        }
        return new SendResult(receipt, verifies(receipt, score.scoreId()), millis);
    }

    /** The server key pinned at enrollment. */
    public String pinnedServerKey() {
        return identity.value(SERVER_KEY).orElseThrow(() -> new IllegalStateException("enroll first"));
    }

    /** True only for an accepted receipt of this evaluation, signed with the pinned server key. */
    public boolean verifies(Receipt receipt, String scoreId) {
        return receipt.scoreId().equals(scoreId) && receiptIsGenuine(receipt, pinnedServerKey());
    }

    /** True only for an accepted receipt whose server signature matches its position and record. */
    public static boolean receiptIsGenuine(Receipt receipt, String serverPublicKey) {
        return receipt.accepted() && Ed25519Keys.verify(serverPublicKey,
                Receipt.signedBytes(receipt.scoreId(), receipt.position(), receipt.recordHash()), receipt.serverSignature());
    }
}
