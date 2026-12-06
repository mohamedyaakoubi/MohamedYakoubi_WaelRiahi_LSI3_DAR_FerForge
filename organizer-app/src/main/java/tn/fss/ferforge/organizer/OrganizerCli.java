package tn.fss.ferforge.organizer;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import tn.fss.ferforge.common.crypto.ClientIdentity;
import tn.fss.ferforge.common.dto.CommandResult;
import tn.fss.ferforge.common.dto.EnrollResult;
import tn.fss.ferforge.common.rmi.RmiTimeouts;
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * The organizer's command-line tool (design F1). It never prints a code: the bootstrap code is read
 * from the environment, and judges' codes are written to a CSV file readable by its owner only.
 *
 * <pre>
 * enroll                                       (reads FERFORGE_ORGANIZER_CODE)
 * create-event EVENT.json
 * issue-codes CODES.csv [--hours N] JUDGE[:OWN-TEAM]...
 * revoke-code JUDGE
 * set-on-time TEAM true|false
 * open-round ROUND SECONDS [--reviewers K] [TEAM...]
 * plan REVIEWERS-PER-TEAM [TEAM...]
 * extend-round ROUND SECONDS REASON...
 * close-round ROUND
 * status
 * progress
 * fairness ROUND REPORT.json
 * choose-ranking ROUND raw|adjusted REPORT-FINGERPRINT REASON...
 * digest ROUND TEAM                            (an AI draft of the team's comments; asks again while it is drafted)
 * approve-digest ROUND TEAM DIGEST-FINGERPRINT
 * summary ROUND                                (an AI summary of the last fairness analysis, in plain words)
 * </pre>
 *
 * Environment: {@code FERFORGE_HOST} (default localhost), {@code FERFORGE_ORGANIZER_PROFILE}
 * (key file name in ~/.ferforge, default "organizer").
 */
public final class OrganizerCli {

    private OrganizerCli() {}

    public static void main(String[] args) throws Exception {
        SerialFilters.installJvmFilter();
        RmiTimeouts.install(); // calls end after a time limit instead of waiting on a dead connection
        if (args.length == 0) {
            System.err.println("commands: enroll, create-event, issue-codes, revoke-code, set-on-time, open-round, "
                    + "extend-round, close-round, status, progress, plan, fairness, choose-ranking, digest, approve-digest, summary");
            System.exit(2);
        }
        Map<String, String> env = System.getenv();
        ClientIdentity identity = ClientIdentity.loadOrCreate(Path.of(System.getProperty("user.home"), ".ferforge",
                env.getOrDefault("FERFORGE_ORGANIZER_PROFILE", "organizer") + ".properties"));
        OrganizerClient client = OrganizerClient.connect(env.getOrDefault("FERFORGE_HOST", "localhost"), 1099, identity);
        if (args[0].equals("enroll")) {
            String code = env.getOrDefault("FERFORGE_ORGANIZER_CODE", "");
            EnrollResult result = client.enroll(code);
            System.out.println(result.accepted() ? "enrolled as the organizer" : "refused: " + result.reason());
            System.exit(result.accepted() ? 0 : 1);
        }
        Request request = parse(args);
        CommandResult result = untilReady(() -> client.command(request.command(), request.arguments()), Thread::sleep);
        if (request.codesFile() != null && result.ok()) {
            writeCodes(request.codesFile(), request.arguments(), result.data());
            System.out.println(result.message() + "; written to " + request.codesFile());
        } else {
            Map<String, String> shown = request.reportFile() != null && result.ok()
                    ? writeReport(request.reportFile(), result.data()) : result.data();
            System.out.println((result.ok() ? "" : "refused: ") + result.message());
            new java.util.TreeMap<>(shown).forEach((k, v) -> System.out.println("  " + k + ": " + v));
        }
        System.exit(result.ok() ? 0 : 1);
    }

    /** A parsed command line: the command, its arguments, and the file for issue-codes' codes or fairness' report. */
    record Request(String command, Map<String, Object> arguments, Path codesFile, Path reportFile) {

        Request(String command, Map<String, Object> arguments, Path codesFile) {
            this(command, arguments, codesFile, null);
        }
    }

    static Request parse(String[] args) throws IOException {
        List<String> rest = new ArrayList<>(Arrays.asList(args).subList(1, args.length));
        Map<String, Object> a = new LinkedHashMap<>();
        switch (args[0]) {
            case "create-event" -> {
                need(rest, 1, "create-event EVENT.json");
                return new Request("create-event", EventFile.read(Path.of(rest.get(0))), null);
            }
            case "issue-codes" -> {
                need(rest, 2, "issue-codes CODES.csv [--hours N] JUDGE[:OWN-TEAM]...");
                Path out = Path.of(rest.remove(0));
                int hours = rest.size() >= 2 && rest.get(0).equals("--hours") ? Integer.parseInt(rest.get(1)) : 24;
                if (rest.get(0).equals("--hours")) {
                    rest = rest.subList(2, rest.size());
                }
                List<Map<String, Object>> judges = new ArrayList<>();
                for (String spec : rest) {
                    String[] parts = spec.split(":", 2);
                    judges.add(parts.length == 2 ? Map.of("judgeId", parts[0], "ownTeam", parts[1]) : Map.of("judgeId", parts[0]));
                }
                a.put("judges", judges);
                a.put("validityHours", hours);
                return new Request("issue-codes", a, out);
            }
            case "revoke-code" -> {
                need(rest, 1, "revoke-code JUDGE");
                a.put("judgeId", rest.get(0));
            }
            case "set-on-time" -> {
                need(rest, 2, "set-on-time TEAM true|false");
                a.put("teamId", rest.get(0));
                a.put("onTime", Boolean.parseBoolean(rest.get(1)));
            }
            case "open-round" -> {
                need(rest, 2, "open-round ROUND SECONDS [--reviewers K] [TEAM...]");
                a.put("roundId", rest.get(0));
                a.put("durationSeconds", Integer.parseInt(rest.get(1)));
                List<String> teams = rest.subList(2, rest.size());
                if (teams.size() >= 2 && teams.get(0).equals("--reviewers")) {
                    a.put("reviewersPerTeam", Integer.parseInt(teams.get(1)));
                    teams = teams.subList(2, teams.size());
                }
                if (!teams.isEmpty()) {
                    a.put("teams", teams);
                }
            }
            case "plan" -> {
                need(rest, 1, "plan REVIEWERS-PER-TEAM [TEAM...]");
                a.put("reviewersPerTeam", Integer.parseInt(rest.get(0)));
                if (rest.size() > 1) {
                    a.put("teams", rest.subList(1, rest.size()));
                }
            }
            case "extend-round" -> {
                need(rest, 3, "extend-round ROUND SECONDS REASON...");
                a.put("roundId", rest.get(0));
                a.put("extraSeconds", Integer.parseInt(rest.get(1)));
                a.put("reason", String.join(" ", rest.subList(2, rest.size())));
            }
            case "close-round" -> {
                need(rest, 1, "close-round ROUND");
                a.put("roundId", rest.get(0));
            }
            case "fairness" -> {
                need(rest, 2, "fairness ROUND REPORT.json");
                a.put("roundId", rest.get(0));
                return new Request("fairness", a, null, Path.of(rest.get(1)));
            }
            case "digest" -> {
                need(rest, 2, "digest ROUND TEAM");
                a.put("roundId", rest.get(0));
                a.put("teamId", rest.get(1));
            }
            case "approve-digest" -> {
                need(rest, 3, "approve-digest ROUND TEAM DIGEST-FINGERPRINT");
                a.put("roundId", rest.get(0));
                a.put("teamId", rest.get(1));
                a.put("digestHash", rest.get(2));
            }
            case "summary" -> {
                need(rest, 1, "summary ROUND");
                a.put("roundId", rest.get(0));
            }
            case "choose-ranking" -> {
                need(rest, 4, "choose-ranking ROUND raw|adjusted REPORT-FINGERPRINT REASON...");
                a.put("roundId", rest.get(0));
                a.put("ranking", rest.get(1));
                a.put("reportHash", rest.get(2));
                a.put("reason", String.join(" ", rest.subList(3, rest.size())));
            }
            case "status", "progress" -> {
                // no arguments
            }
            default -> throw new IllegalArgumentException("unknown command " + args[0]);
        }
        return new Request(args[0], a, null);
    }

    private static void need(List<String> rest, int count, String usage) {
        if (rest.size() < count) {
            throw new IllegalArgumentException("usage: " + usage);
        }
    }

    static final int MOST_ASKS = 90;
    static final long PAUSE_MILLIS = 2_000;

    /** Sends a command again while the server answers "working" (the fairness analysis), up to about three minutes. */
    static CommandResult untilReady(Ask ask, Pause pause) throws Exception {
        CommandResult result = ask.send();
        for (int i = 1; i < MOST_ASKS && result.ok() && "working".equals(result.data().get("state")); i++) {
            if (i == 1) {
                System.out.println(result.message());
            }
            pause.millis(PAUSE_MILLIS);
            result = ask.send();
        }
        return result;
    }

    @FunctionalInterface
    interface Ask {
        CommandResult send() throws Exception;
    }

    @FunctionalInterface
    interface Pause {
        void millis(long millis) throws InterruptedException;
    }

    /** Writes the report exactly as its fingerprint covers it; returns what is left to show on the screen. */
    static Map<String, String> writeReport(Path file, Map<String, String> data) throws IOException {
        Files.writeString(file, data.get("report"));
        Map<String, String> shown = new LinkedHashMap<>(data);
        shown.remove("report");
        return shown;
    }

    /** The codes of an issue-codes command go to the codes file, never to the screen (T16). */
    @SuppressWarnings("unchecked")
    static void writeCodes(Path file, Map<String, Object> arguments, Map<String, String> codes) throws IOException {
        Map<String, String> ownTeams = new LinkedHashMap<>();
        for (Map<String, Object> judge : (List<Map<String, Object>>) arguments.get("judges")) {
            ownTeams.put((String) judge.get("judgeId"), (String) judge.getOrDefault("ownTeam", ""));
        }
        CodesFile.write(file, ownTeams, codes);
    }
}
