package tn.fss.ferforge.audit;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import tn.fss.ferforge.common.record.RecordChain;

/**
 * Runs the audit on files (design F10, F11):
 * {@code java -jar ferforge-audit.jar RECORD [COMMENTS] [--anchors TOPIC --event NAME]}. With
 * {@code --anchors}, the anchors of the event on that Hedera testnet topic are checked against the
 * record, through the public mirror node. Exit code 0 when nothing is wrong, 1 when a problem is
 * found, 2 when the files or the mirror node cannot be read.
 */
public final class AuditCli {

    private static final String USAGE = "usage: java -jar ferforge-audit.jar RECORD-FILE [COMMENTS-FILE] [--anchors TOPIC --event NAME]";

    private AuditCli() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err, MirrorNode.testnet()));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        return run(args, out, err, null);
    }

    static int run(String[] args, PrintStream out, PrintStream err, MirrorNode mirror) {
        List<String> files = new ArrayList<>();
        String topic = null;
        String event = null;
        for (int i = 0; i < args.length; i++) {
            if (args[i].equals("--anchors") && i + 1 < args.length) {
                topic = args[++i];
            } else if (args[i].equals("--event") && i + 1 < args.length) {
                event = args[++i];
            } else if (args[i].startsWith("--")) {
                err.println(USAGE);
                return 2;
            } else {
                files.add(args[i]);
            }
        }
        if (files.isEmpty() || files.size() > 2 || (topic == null) != (event == null) || (topic != null && mirror == null)) {
            err.println(USAGE);
            return 2;
        }
        try {
            List<String> record = Files.readAllLines(Path.of(files.get(0)), StandardCharsets.UTF_8);
            List<String> comments = files.size() == 2 ? Files.readAllLines(Path.of(files.get(1)), StandardCharsets.UTF_8) : null;
            Audit.Report report = Audit.check(record, comments);
            List<String> text = new ArrayList<>(Audit.describe(report, Path.of(files.get(0)).getFileName().toString()));
            List<String> problems = new ArrayList<>(report.problems());
            if (topic != null && report.records() > 0) { // a broken chain is not compared with anything
                AnchorAudit.Result anchors = AnchorAudit.check(RecordChain.verify(record), event, mirror.topic(topic), mirror.messages(topic));
                int problemsBlock = indexOfProblems(text);
                text.add(problemsBlock, anchors.describe(report.records()));
                anchors.problems().forEach(problem -> problems.add("anchor: " + problem));
            }
            text.subList(indexOfProblems(text), text.size()).clear();
            text.add(problems.isEmpty() ? "problems: none" : "problems: " + problems.size());
            problems.forEach(problem -> text.add("  " + problem));
            text.forEach(out::println);
            return problems.isEmpty() ? 0 : 1;
        } catch (IOException | UncheckedIOException e) {
            err.println("cannot read the files: " + e.getMessage());
            return 2;
        } catch (MirrorNode.NotFound e) {
            err.println(e.getMessage());
            return 2;
        } catch (Exception e) {
            err.println("cannot read the mirror node (" + e.getClass().getSimpleName() + ")");
            return 2;
        }
    }

    private static int indexOfProblems(List<String> text) {
        for (int i = text.size() - 1; i >= 0; i--) {
            if (text.get(i).startsWith("problems: ")) {
                return i;
            }
        }
        throw new IllegalStateException("the report has no problems line");
    }
}
