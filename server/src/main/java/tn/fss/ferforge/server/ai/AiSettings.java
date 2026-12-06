package tn.fss.ferforge.server.ai;

import java.util.Map;
import java.util.Optional;

/** The AI helpers' settings: the Google Cloud project that pays, and the spending caps (F15). */
public record AiSettings(String project, Caps caps) {

    private static final double TOTAL_USD = 30;
    private static final double PER_DAY_USD = 5;
    private static final double PER_JUDGE_USD = 0.75;
    private static final double ORGANIZER_USD = 3;

    /** The helpers are on only when {@code FERFORGE_AI_PROJECT} is set; each cap has a default. */
    public static Optional<AiSettings> fromEnvironment(Map<String, String> env) {
        String project = env.getOrDefault("FERFORGE_AI_PROJECT", "").strip();
        if (project.isEmpty()) {
            return Optional.empty();
        }
        return Optional.of(new AiSettings(project, new Caps(
                usd(env, "FERFORGE_AI_TOTAL_USD", TOTAL_USD),
                usd(env, "FERFORGE_AI_DAY_USD", PER_DAY_USD),
                usd(env, "FERFORGE_AI_JUDGE_USD", PER_JUDGE_USD),
                usd(env, "FERFORGE_AI_ORGANIZER_USD", ORGANIZER_USD))));
    }

    /** A cap that is not a plain amount stops the start: "NaN" would compare as never reached. */
    private static double usd(Map<String, String> env, String name, double byDefault) {
        String text = env.getOrDefault(name, "").strip();
        if (text.isEmpty()) {
            return byDefault;
        }
        if (!text.matches("[0-9]{1,6}([.][0-9]{1,6})?")) {
            throw new IllegalArgumentException(name + " must be an amount in dollars, such as 0.75");
        }
        return Double.parseDouble(text);
    }
}
