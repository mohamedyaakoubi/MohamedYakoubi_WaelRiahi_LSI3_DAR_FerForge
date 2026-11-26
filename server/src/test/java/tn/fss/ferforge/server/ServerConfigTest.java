package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** The same image runs on a laptop and on the cloud machine: settings come from the environment. */
class ServerConfigTest {

    @Test
    void defaultsApplyWhenNothingIsSet() {
        ServerConfig config = ServerConfig.fromEnvironment(Map.of());
        assertEquals(Path.of("data"), config.dataDir());
        assertEquals(1099, config.registryPort());
        assertEquals(1100, config.objectPort());
        assertEquals("tcp://0.0.0.0:61616", config.brokerBind());
        assertEquals("R1", config.roundId());
        assertEquals(List.of("team-A", "team-B"), config.teams());
        assertEquals(3600, config.roundSeconds());
        assertEquals(Map.of(), config.enrollmentCodes());
    }

    @Test
    void environmentValuesAreRead() {
        ServerConfig config = ServerConfig.fromEnvironment(Map.of(
                "FERFORGE_DATA", "/data",
                "FERFORGE_RMI_PORT", "2099",
                "FERFORGE_OBJECT_PORT", "2100",
                "FERFORGE_BROKER_BIND", "tcp://127.0.0.1:0",
                "FERFORGE_ROUND_ID", "R7",
                "FERFORGE_TEAMS", " team-X , team-Y ",
                "FERFORGE_ROUND_SECONDS", "90",
                "FERFORGE_ENROLL_CODES", "judge-1:CODE1, judge-2:CODE2"));
        assertEquals(Path.of("/data"), config.dataDir());
        assertEquals(2099, config.registryPort());
        assertEquals(2100, config.objectPort());
        assertEquals("tcp://127.0.0.1:0", config.brokerBind());
        assertEquals("R7", config.roundId());
        assertEquals(List.of("team-X", "team-Y"), config.teams());
        assertEquals(90, config.roundSeconds());
        assertEquals(Map.of("CODE1", "judge-1", "CODE2", "judge-2"), config.enrollmentCodes());
    }

    @Test
    void incompletePairsAreSkipped() {
        assertEquals(Map.of("CODE1", "judge-1"),
                ServerConfig.parseCodes("judge-1:CODE1,broken,:CODE3,judge-4:, ,judge-5"));
    }

    @Test
    void aCodeListedTwiceStopsTheStartWithoutQuotingIt() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> ServerConfig.parseCodes("judge-1:SECRET1,judge-2:SECRET1"));
        assertEquals("an enrollment code is listed twice", error.getMessage());
        assertFalse(error.getMessage().contains("SECRET1"));
    }

    @Test
    void aJudgeWithTwoCodesStopsTheStart() {
        var error = assertThrows(IllegalArgumentException.class,
                () -> ServerConfig.parseCodes("judge-1:SECRET1,judge-1:SECRET2"));
        assertEquals("judge judge-1 has two enrollment codes", error.getMessage());
    }
}
