package tn.fss.ferforge.organizer;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import tn.fss.ferforge.common.dto.CommandResult;
import org.junit.jupiter.api.io.TempDir;

/** F1: what each command line sends, and where codes go (never to the screen; T16). */
class OrganizerCliTest {

    @TempDir
    Path dir;

    @Test
    void roundCommandsCarryTheirArguments() throws Exception {
        var open = OrganizerCli.parse(new String[] {"open-round", "R1", "600", "team-01", "team-02"});
        assertEquals("open-round", open.command());
        assertEquals(Map.of("roundId", "R1", "durationSeconds", 600, "teams", List.of("team-01", "team-02")), open.arguments());
        assertNull(open.codesFile());
        var extend = OrganizerCli.parse(new String[] {"extend-round", "R1", "120", "network", "cut", "in", "room", "2"});
        assertEquals(Map.of("roundId", "R1", "extraSeconds", 120, "reason", "network cut in room 2"), extend.arguments());
        assertEquals(Map.of("roundId", "R1"), OrganizerCli.parse(new String[] {"close-round", "R1"}).arguments());
        assertEquals(Map.of("teamId", "team-03", "onTime", false),
                OrganizerCli.parse(new String[] {"set-on-time", "team-03", "false"}).arguments());
        assertEquals(Map.of(), OrganizerCli.parse(new String[] {"status"}).arguments());
    }

    @Test
    void aRoundCanBePlannedWithKReviewersPerTeam() throws Exception {
        assertEquals(Map.of("roundId", "R1", "durationSeconds", 600, "reviewersPerTeam", 3, "teams", List.of("team-01")),
                OrganizerCli.parse(new String[] {"open-round", "R1", "600", "--reviewers", "3", "team-01"}).arguments());
        assertEquals(Map.of("reviewersPerTeam", 2), OrganizerCli.parse(new String[] {"plan", "2"}).arguments());
        assertEquals(Map.of("reviewersPerTeam", 2, "teams", List.of("team-01", "team-02")),
                OrganizerCli.parse(new String[] {"plan", "2", "team-01", "team-02"}).arguments());
        assertEquals("usage: plan REVIEWERS-PER-TEAM [TEAM...]",
                assertThrows(IllegalArgumentException.class, () -> OrganizerCli.parse(new String[] {"plan"})).getMessage());
    }

    @Test
    void theFairnessReportGoesToAFileAndAChoiceCitesIt() throws Exception {
        var fairness = OrganizerCli.parse(new String[] {"fairness", "R1", "report.json"});
        assertEquals(Map.of("roundId", "R1"), fairness.arguments());
        assertEquals(Path.of("report.json"), fairness.reportFile());
        assertEquals(Map.of("roundId", "R1", "ranking", "adjusted", "reportHash", "abc", "reason", "one harsh judge"),
                OrganizerCli.parse(new String[] {"choose-ranking", "R1", "adjusted", "abc", "one", "harsh", "judge"}).arguments());
        assertEquals("usage: fairness ROUND REPORT.json",
                assertThrows(IllegalArgumentException.class, () -> OrganizerCli.parse(new String[] {"fairness", "R1"})).getMessage());
        assertEquals("usage: choose-ranking ROUND raw|adjusted REPORT-FINGERPRINT REASON...", assertThrows(IllegalArgumentException.class,
                () -> OrganizerCli.parse(new String[] {"choose-ranking", "R1", "raw", "abc"})).getMessage());
    }

    @Test
    void theReportFileHoldsExactlyWhatTheFingerprintCovers() throws Exception {
        Path file = dir.resolve("report.json");
        assertEquals(Map.of("reportHash", "h"), OrganizerCli.writeReport(file, Map.of("report", "{\"flags\":[]}", "reportHash", "h")));
        assertEquals("{\"flags\":[]}", Files.readString(file, StandardCharsets.UTF_8), "no line end added: the hash must match the file");
    }

    @Test
    void issueCodesTakesOwnTeamsAndAValidity() throws Exception {
        var request = OrganizerCli.parse(new String[] {"issue-codes", "codes.csv", "--hours", "48", "rev-1:team-01", "judge-1"});
        assertEquals(Path.of("codes.csv"), request.codesFile());
        assertEquals(48, request.arguments().get("validityHours"));
        assertEquals(List.of(Map.of("judgeId", "rev-1", "ownTeam", "team-01"), Map.of("judgeId", "judge-1")),
                request.arguments().get("judges"));
        assertEquals(24, OrganizerCli.parse(new String[] {"issue-codes", "c.csv", "judge-1"}).arguments().get("validityHours"));
    }

    @Test
    void missingArgumentsShowTheUsage() {
        assertEquals("usage: open-round ROUND SECONDS [--reviewers K] [TEAM...]",
                assertThrows(IllegalArgumentException.class, () -> OrganizerCli.parse(new String[] {"open-round", "R1"})).getMessage());
        assertEquals("unknown command delete",
                assertThrows(IllegalArgumentException.class, () -> OrganizerCli.parse(new String[] {"delete"})).getMessage());
    }

    @Test
    void codesGoToAFileWithOneLinePerJudge() throws Exception {
        Path file = dir.resolve("codes.csv");
        Map<String, Object> arguments = Map.of("judges", List.of(Map.of("judgeId", "rev-1", "ownTeam", "team-01"),
                Map.of("judgeId", "judge-1")));
        OrganizerCli.writeCodes(file, arguments, Map.of("rev-1", "AAAA-BBBB", "judge-1", "CCCC-DDDD"));
        List<String> lines = Files.readAllLines(file, StandardCharsets.UTF_8);
        assertEquals("judgeId,ownTeam,code", lines.get(0));
        assertEquals(3, lines.size());
        assertEquals(true, lines.contains("rev-1,team-01,AAAA-BBBB"));
        assertEquals(true, lines.contains("judge-1,,CCCC-DDDD"));
    }

    @Test
    void aSecondIssueAddsItsCodesAndKeepsTheFirstOnes() throws Exception {
        Path file = dir.resolve("codes.csv");
        OrganizerCli.writeCodes(file, Map.of("judges", List.of(Map.of("judgeId", "rev-1"))), Map.of("rev-1", "AAAA-BBBB"));
        OrganizerCli.writeCodes(file, Map.of("judges", List.of(Map.of("judgeId", "rev-2", "ownTeam", "team-02"))),
                Map.of("rev-2", "CCCC-DDDD"));
        assertEquals(List.of("judgeId,ownTeam,code", "rev-1,,AAAA-BBBB", "rev-2,team-02,CCCC-DDDD"),
                Files.readAllLines(file, StandardCharsets.UTF_8));
    }

    @Test
    void theCodesFileIsReadableByItsOwnerOnly() throws Exception {
        assumeTrue(dir.getFileSystem().supportedFileAttributeViews().contains("posix"),
                "POSIX permissions exist on Linux machines and in CI, not on Windows");
        Path file = dir.resolve("codes.csv");
        OrganizerCli.writeCodes(file, Map.of("judges", List.of(Map.of("judgeId", "j"))), Map.of("j", "CODE"));
        assertEquals(PosixFilePermissions.fromString("rw-------"), Files.getPosixFilePermissions(file));
    }

    @Test
    void aWorkingAnswerIsAskedAgainUntilTheReportIsThere() throws Exception {
        CommandResult working = CommandResult.done("the analysis is running", Map.of("state", "working"));
        CommandResult report = CommandResult.done("fairness of round R1: 0 flags", Map.of("reportHash", "ab"));
        Deque<CommandResult> answers = new ArrayDeque<>(List.of(working, working, report));
        List<Long> pauses = new ArrayList<>();
        assertEquals(report, OrganizerCli.untilReady(answers::pop, pauses::add));
        assertEquals(List.of(OrganizerCli.PAUSE_MILLIS, OrganizerCli.PAUSE_MILLIS), pauses);
        CommandResult refused = CommandResult.refused("no round R9");
        assertEquals(refused, OrganizerCli.untilReady(() -> refused, pauses::add), "any other answer is shown at once");
        int[] asks = {0};
        assertEquals(working, OrganizerCli.untilReady(() -> {
            asks[0]++;
            return working;
        }, millis -> { }), "an analysis that never ends stops the waiting");
        assertEquals(OrganizerCli.MOST_ASKS, asks[0]);
    }
}
