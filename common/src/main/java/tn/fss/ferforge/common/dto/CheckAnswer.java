package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * The answer to a {@link CheckRequest}: {@link #WORKING} (ask again with the same request),
 * {@link #READY} with the advice, {@link #OFF} when the helper cannot answer now, or {@link #REFUSED}
 * with the reason. It is advice only: the judge decides and can always send.
 */
public record CheckAnswer(String state, boolean consistent, String text) implements Serializable {

    public static final String WORKING = "working";
    public static final String READY = "ready";
    public static final String OFF = "off";
    public static final String REFUSED = "refused";

    public static CheckAnswer working() {
        return new CheckAnswer(WORKING, true, "");
    }

    public static CheckAnswer ready(boolean consistent, String reason) {
        return new CheckAnswer(READY, consistent, reason);
    }

    public static CheckAnswer off(String why) {
        return new CheckAnswer(OFF, true, why);
    }

    public static CheckAnswer refused(String why) {
        return new CheckAnswer(REFUSED, true, why);
    }
}
