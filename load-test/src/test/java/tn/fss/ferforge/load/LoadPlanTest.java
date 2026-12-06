package tn.fss.ferforge.load;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** N2 and threat model T90, T91: which judges one load process runs, and how many send heartbeats. */
class LoadPlanTest {

    private static final String CODE_1 = "ABCDEFGHJKLMNPQRSTUVWXYZ";
    private static final List<String> CODES = List.of(
            "judgeId,ownTeam,code",
            "judge-01,," + CODE_1,
            "judge-02,,BCDEFGHJKLMNPQRSTUVWXYZA",
            "judge-03,,CDEFGHJKLMNPQRSTUVWXYZAB",
            "judge-04,,DEFGHJKLMNPQRSTUVWXYZABC",
            "",
            "judge-05,,EFGHJKLMNPQRSTUVWXYZABCD");

    private static Map<String, String> env(String... pairs) {
        Map<String, String> env = new HashMap<>();
        for (int i = 0; i < pairs.length; i += 2) {
            env.put(pairs[i], pairs[i + 1]);
        }
        return env;
    }

    @Test
    void takesTheGivenSliceOfTheCodesFileSkippingTheHeaderAndBlankLines() {
        LoadPlan plan = LoadPlan.from(env("FERFORGE_JUDGE_FROM", "1", "FERFORGE_JUDGE_COUNT", "3"), CODES);
        assertEquals(List.of("judge-02", "judge-03", "judge-04"), plan.judges().stream().map(LoadPlan.Judge::id).toList());
        assertEquals("BCDEFGHJKLMNPQRSTUVWXYZA", plan.judges().get(0).code());
    }

    @Test
    void byDefaultEveryJudgeOfTheFileAndAsManyHeartbeatsAsTheLimitAllows() {
        LoadPlan plan = LoadPlan.from(env(), CODES);
        assertEquals(5, plan.judges().size());
        assertEquals(LoadPlan.MAX_BEAT_JUDGES, plan.beatJudges());
        assertEquals("localhost", plan.host());
    }

    @Test
    void heartbeatsGoForAtMostFourJudgesFromOneProcessSoOneAddressNeverSendsMoreThanFiveInOneSecond() {
        List<String> many = new java.util.ArrayList<>(List.of("judgeId,ownTeam,code"));
        for (int i = 1; i <= 30; i++) {
            many.add("judge-" + i + ",," + CODE_1);
        }
        assertEquals(LoadPlan.MAX_BEAT_JUDGES, LoadPlan.from(env(), many).beatJudges(), "the default stays under the limit");
        // Judges that enrolled together send in the same second: the worst second holds one packet per
        // judge, plus one more when a delayed heartbeat is sent late. The server takes 5 (threat model T40).
        assertTrue(LoadPlan.MAX_BEAT_JUDGES + 1 <= 5, "under the server's 5 packets a second per address");
        IllegalArgumentException tooMany = assertThrows(IllegalArgumentException.class,
                () -> LoadPlan.from(env("FERFORGE_BEAT_JUDGES", "5"), many));
        assertTrue(tooMany.getMessage().contains("5 heartbeats a second"), tooMany.getMessage());
        assertEquals(0, LoadPlan.from(env("FERFORGE_BEAT_JUDGES", "0"), many).beatJudges());
    }

    @Test
    void refusesASliceOutsideTheFileWithoutQuotingAnyCode() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LoadPlan.from(env("FERFORGE_JUDGE_FROM", "4", "FERFORGE_JUDGE_COUNT", "3"), CODES));
        assertFalse(e.getMessage().contains(CODE_1));
        assertThrows(IllegalArgumentException.class, () -> LoadPlan.from(env(), List.of("judgeId,ownTeam,code")));
    }

    @Test
    void aBrokenLineIsRefusedWithoutQuotingIt() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> LoadPlan.from(env(), List.of("judgeId,ownTeam,code", "judge-01 " + CODE_1)));
        assertFalse(e.getMessage().contains(CODE_1), e.getMessage());
        assertTrue(e.getMessage().contains("line 2"), e.getMessage());
    }

    @Test
    void thePlanAndItsJudgesNeverShowACode() {
        LoadPlan plan = LoadPlan.from(env(), CODES);
        assertFalse(plan.toString().contains(CODE_1), "threat model T91");
        assertFalse(plan.judges().get(0).toString().contains(CODE_1));
        assertTrue(plan.judges().get(0).toString().contains("judge-01"));
    }

    @Test
    void readsPauseStartTimeAndSeed() {
        LoadPlan plan = LoadPlan.from(env("FERFORGE_HOST", "10.0.0.5", "FERFORGE_PAUSE_MS", "1500",
                "FERFORGE_START_AT", "1765000000000", "FERFORGE_SEED", "42", "FERFORGE_STAY_S", "20"), CODES);
        assertEquals("10.0.0.5", plan.host());
        assertEquals(1500, plan.pauseMillis());
        assertEquals(1_765_000_000_000L, plan.startAtMillis());
        assertEquals(42, plan.seed());
        assertEquals(20_000, plan.stayMillis());
    }

    @Test
    void aJudgesPausesVaryBetweenHalfAndOneAndAHalfTimesTheMean() {
        LoadPlan plan = LoadPlan.from(env("FERFORGE_PAUSE_MS", "1000", "FERFORGE_SEED", "7"), CODES);
        java.util.Random random = new java.util.Random(plan.seed());
        for (int i = 0; i < 1000; i++) {
            long pause = plan.nextPause(random);
            assertTrue(pause >= 500 && pause <= 1500, String.valueOf(pause));
        }
        assertEquals(0, LoadPlan.from(env("FERFORGE_PAUSE_MS", "0"), CODES).nextPause(random), "burst mode");
    }
}
