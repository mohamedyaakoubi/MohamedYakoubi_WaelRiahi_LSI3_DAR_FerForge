package tn.fss.ferforge.server.ai;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.function.Supplier;

/**
 * The only way the server reaches a language model (F15). Before a call, its worst
 * case is RESERVED against every cap: the prompt at the input price, as if one token were three
 * bytes, and the most output allowed at the output price. If the money spent plus everything
 * reserved could pass a cap, the call is not made. The call itself runs outside the lock, so judges
 * do not queue behind each other's slow answers, and two calls can never use the same last dollar.
 * After it, the reservation is replaced by one ledger line with the tokens the provider reported; a
 * failed call is written down at its worst case, because it may have been billed. The same press
 * (the same person, purpose and request id) is counted once, also while its answer is on its way. A
 * model without a known price is refused.
 */
public final class MeteredModel {

    private static final int BYTES_PER_TOKEN = 3; // about 4 letters in English: 3 bytes keeps the estimate on the high side
    private static final int REMEMBERED_PRESSES = 1_000;

    private final ModelClient client;
    private final Ledger ledger;
    private final Caps caps;
    private final Supplier<Instant> clock;
    private final Map<String, Double> reservedBy = new HashMap<>(); // person -> worst case of the calls on their way
    private final Map<String, CompletableFuture<ModelClient.Reply>> presses = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, CompletableFuture<ModelClient.Reply>> eldest) {
            return size() > REMEMBERED_PRESSES && eldest.getValue().isDone();
        }
    };

    public MeteredModel(ModelClient client, Ledger ledger, Caps caps, Supplier<Instant> clock) {
        this.client = client;
        this.ledger = ledger;
        this.caps = caps;
        this.clock = clock;
    }

    public Ledger ledger() {
        return ledger;
    }

    /** Asks the model for {@code who} (a judge's id or {@link Caps#ORGANIZER}), for {@code purpose}, once per request id. */
    public ModelClient.Reply generate(String requestId, String who, String purpose, ModelClient.Prompt prompt) throws Exception {
        String press = who + "|" + purpose + "|" + requestId; // an id is never shared between people
        Instant now = clock.get();
        Prices.Price price = Prices.of(prompt.model(), now);
        long promptTokens = (bytes(prompt.system()) + bytes(prompt.text())) / BYTES_PER_TOKEN + 1;
        double worst = price.of(promptTokens, prompt.maxOutputTokens());
        CompletableFuture<ModelClient.Reply> mine = new CompletableFuture<>();
        CompletableFuture<ModelClient.Reply> earlier;
        synchronized (this) {
            earlier = presses.get(press);
            if (earlier == null) {
                reserve(who, now, worst);
                presses.put(press, mine);
            }
        }
        if (earlier != null) {
            return answerOf(earlier);
        }
        try {
            ModelClient.Reply reply;
            try {
                reply = client.generate(prompt);
            } catch (Exception e) {
                settle(who, worst, new Ledger.Entry(now, purpose, who, prompt.model(), promptTokens, prompt.maxOutputTokens(), worst,
                        e.getClass().getSimpleName()));
                throw e;
            }
            settle(who, worst, new Ledger.Entry(now, purpose, who, prompt.model(), reply.inputTokens(), reply.outputTokens(),
                    price.of(reply.inputTokens(), reply.outputTokens()), "ok"));
            mine.complete(reply);
            return reply;
        } finally {
            if (!mine.isDone()) { // failed: the person may press again, and nobody keeps waiting for this answer
                synchronized (this) {
                    presses.remove(press);
                }
                mine.completeExceptionally(new IOException("the AI call failed"));
            }
        }
    }

    /** Sets the call's worst case aside, or refuses the call. The caller holds the lock. */
    private void reserve(String who, Instant now, double worst) {
        double onTheirWay = reservedBy.values().stream().mapToDouble(Double::doubleValue).sum();
        check(caps.totalUsd(), ledger.spent() + onTheirWay, worst, "the total AI budget");
        check(caps.capOf(who), ledger.spentBy(who) + reservedBy.getOrDefault(who, 0.0), worst, "the AI budget of " + who);
        check(caps.perDayUsd(), ledger.spentSince(now.truncatedTo(ChronoUnit.DAYS)) + onTheirWay, worst, "today's AI budget");
        reservedBy.merge(who, worst, Double::sum);
    }

    /**
     * Replaces a reservation by what the call cost, in one step, so no other call sees a gap between
     * them. If the ledger cannot be written, the reservation stays: the money keeps counting.
     */
    private synchronized void settle(String who, double worst, Ledger.Entry entry) throws IOException {
        ledger.record(entry);
        reservedBy.computeIfPresent(who, (w, reserved) -> reserved - worst < 1e-12 ? null : reserved - worst);
    }

    private static ModelClient.Reply answerOf(CompletableFuture<ModelClient.Reply> earlier) throws Exception {
        try {
            return earlier.get();
        } catch (ExecutionException e) {
            throw new IOException("the AI call failed");
        }
    }

    private static long bytes(String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static void check(double cap, double spent, double worst, String what) {
        if (spent + worst > cap) {
            throw new BudgetExceeded(String.format(Locale.ROOT,
                    "%s is %.4f dollars, %.4f are spent or on their way, and the next call may cost %.4f", what, cap, spent, worst));
        }
    }
}
