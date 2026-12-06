package tn.fss.ferforge.server.ai;

import java.time.Instant;

/**
 * The model prices the meter knows (F15). A model without a price here is refused, so a new model
 * cannot be used before its price is written down. Read on cloud.google.com/model-garden/pricing on
 * 2026-12-06, for non-global locations such as {@code eu}, which cost 10% more than the global one:
 * Gemini 3.8 Flash is $0.825 / $4.125 per million input / output tokens through December 31, 2026,
 * then $1.65 / $8.25. Output means "response and reasoning". A new price is a new dated line here.
 */
public final class Prices {

    /** Dollars per million tokens. */
    public record Price(double inputPerMillion, double outputPerMillion) {

        public double of(long inputTokens, long outputTokens) {
            return inputTokens * inputPerMillion / 1_000_000 + outputTokens * outputPerMillion / 1_000_000;
        }
    }

    private static final Instant NEW_PRICE = Instant.parse("2027-01-01T00:00:00Z");

    private Prices() {}

    /** The price of a call made at {@code when}, or a refusal for a model without a known price. */
    public static Price of(String model, Instant when) {
        if ("gemini-3.8-flash".equals(model)) {
            return when.isBefore(NEW_PRICE) ? new Price(0.825, 4.125) : new Price(1.65, 8.25);
        }
        throw new BudgetExceeded("no price is known for " + model + ": the call is refused");
    }
}
