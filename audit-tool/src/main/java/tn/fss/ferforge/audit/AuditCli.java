package tn.fss.ferforge.audit;

import java.io.IOException;
import java.io.PrintStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

/**
 * Runs the audit on files (design F10): {@code java -jar ferforge-audit.jar RECORD [COMMENTS]}.
 * Exit code 0 when nothing is wrong, 1 when a problem is found, 2 when the files cannot be read.
 */
public final class AuditCli {

    private AuditCli() {}

    public static void main(String[] args) {
        System.exit(run(args, System.out, System.err));
    }

    static int run(String[] args, PrintStream out, PrintStream err) {
        if (args.length < 1 || args.length > 2) {
            err.println("usage: java -jar ferforge-audit.jar RECORD-FILE [COMMENTS-FILE]");
            return 2;
        }
        try {
            List<String> record = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
            List<String> comments = args.length == 2 ? Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8) : null;
            Audit.Report report = Audit.check(record, comments);
            Audit.describe(report, Path.of(args[0]).getFileName().toString()).forEach(out::println);
            return report.ok() ? 0 : 1;
        } catch (IOException | UncheckedIOException e) {
            err.println("cannot read the files: " + e.getMessage());
            return 2;
        }
    }
}
