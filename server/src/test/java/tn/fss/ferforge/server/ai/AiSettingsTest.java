package tn.fss.ferforge.server.ai;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** F15: the helpers are off unless asked for, and a cap is always a real amount. */
class AiSettingsTest {

    @Test
    void withoutAProjectTheHelpersAreOff() {
        assertEquals(Optional.empty(), AiSettings.fromEnvironment(Map.of("FERFORGE_AI_TOTAL_USD", "5")));
        assertEquals(Optional.empty(), AiSettings.fromEnvironment(Map.of("FERFORGE_AI_PROJECT", "  ")));
    }

    @Test
    void theCapsHaveDefaultsAndCanBeSet() {
        assertEquals(Optional.of(new AiSettings("p", new Caps(30, 5, 0.75, 3))),
                AiSettings.fromEnvironment(Map.of("FERFORGE_AI_PROJECT", "p")));
        assertEquals(Optional.of(new AiSettings("p", new Caps(4, 2, 0, 1.5))),
                AiSettings.fromEnvironment(Map.of("FERFORGE_AI_PROJECT", "p", "FERFORGE_AI_TOTAL_USD", "4",
                        "FERFORGE_AI_DAY_USD", "2", "FERFORGE_AI_JUDGE_USD", "0", "FERFORGE_AI_ORGANIZER_USD", "1.5")));
    }

    @ParameterizedTest
    @ValueSource(strings = {"NaN", "Infinity", "-1", "1e9", "five", "0,75"})
    void aCapThatIsNotAPlainAmountStopsTheStart(String cap) {
        assertThrows(IllegalArgumentException.class,
                () -> AiSettings.fromEnvironment(Map.of("FERFORGE_AI_PROJECT", "p", "FERFORGE_AI_TOTAL_USD", cap)));
    }
}
