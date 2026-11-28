package tn.fss.ferforge.common.dto;

import java.io.Serializable;
import java.util.List;

/**
 * What a judge app needs to know about the current round: its teams, the grid to build the form
 * from, and the time left. {@code remainingMillis} is measured by the server (design section 5);
 * the app counts down from it with its own monotonic clock. With no event or no round yet, the
 * round id and nonce are empty and the grid is null.
 */
public record RoundView(String roundId, List<TeamView> teams, boolean open, long remainingMillis, String nonce,
                        String serverPublicKey, Grid grid) implements Serializable {

    public RoundView {
        teams = List.copyOf(teams);
    }

    public static RoundView none(String serverPublicKey) {
        return new RoundView("", List.of(), false, 0, "", serverPublicKey, null);
    }
}
