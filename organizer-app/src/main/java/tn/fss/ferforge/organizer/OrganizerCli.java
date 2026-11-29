package tn.fss.ferforge.organizer;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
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
import tn.fss.ferforge.common.security.OwnerOnlyFiles;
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
 * open-round ROUND SECONDS [TEAM...]
 * extend-round ROUND SECONDS REASON...
 * close-round ROUND
 * status
 * </pre>
 *
 * Environment: {@code FERFORGE_HOST} (default localhost), {@code FERFORGE_ORGANIZER_PROFILE}
 * (key file name in ~/.ferforge, default "organizer").
 */
public final class OrganizerCli {

    private OrganizerCli() {}

    public static void main(String[] args) throws Exception {
        SerialFilters.installJvmFilter();
        if (args.length == 0) {
            System.err.println("commands: enroll, create-event, issue-codes, revoke-code, set-on-time, open-round, "
                    + "extend-round, close-round, status");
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
        CommandResult result = client.command(request.command(), request.arguments());
        if (request.codesFile() != null && result.ok()) {
            writeCodes(request.codesFile(), request.arguments(), result.data());
            System.out.println(result.message() + "; written to " + request.codesFile());
        } else {
            System.out.println((result.ok() ? "" : "refused: ") + result.message());
            new java.util.TreeMap<>(result.data()).forEach((k, v) -> System.out.println("  " + k + ": " + v));
        }
        System.exit(result.ok() ? 0 : 1);
    }

    /** A parsed command line: the command, its arguments, and where codes go for issue-codes. */
    record Request(String command, Map<String, Object> arguments, Path codesFile) {}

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
                need(rest, 2, "open-round ROUND SECONDS [TEAM...]");
                a.put("roundId", rest.get(0));
                a.put("durationSeconds", Integer.parseInt(rest.get(1)));
                if (rest.size() > 2) {
                    a.put("teams", rest.subList(2, rest.size()));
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
            case "status" -> {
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

    /**
     * One line per judge: id, own team, code. A later run adds its lines to the same file instead of
     * replacing it: the server keeps only fingerprints, so a code lost from this file before it was
     * handed out could never be shown again. The file is readable by its owner only (T16).
     */
    @SuppressWarnings("unchecked")
    static void writeCodes(Path file, Map<String, Object> arguments, Map<String, String> codes) throws IOException {
        Map<String, String> ownTeams = new LinkedHashMap<>();
        for (Map<String, Object> judge : (List<Map<String, Object>>) arguments.get("judges")) {
            ownTeams.put((String) judge.get("judgeId"), (String) judge.getOrDefault("ownTeam", ""));
        }
        String before = Files.exists(file) ? Files.readString(file, StandardCharsets.UTF_8) : "";
        StringBuilder text = new StringBuilder(before.isBlank() ? "judgeId,ownTeam,code\n" : before);
        if (text.charAt(text.length() - 1) != '\n') {
            text.append('\n');
        }
        for (Map.Entry<String, String> code : codes.entrySet()) {
            text.append(code.getKey()).append(',').append(ownTeams.getOrDefault(code.getKey(), "")).append(',')
                    .append(code.getValue()).append('\n');
        }
        OwnerOnlyFiles.write(file, text.toString().getBytes(StandardCharsets.UTF_8));
    }
}
