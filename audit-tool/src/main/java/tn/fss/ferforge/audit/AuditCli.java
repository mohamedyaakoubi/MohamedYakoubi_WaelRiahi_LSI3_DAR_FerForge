package tn.fss.ferforge.audit;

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
        if (args.length < 1 || args.length > 2) {
            System.err.println("usage: java -jar ferforge-audit.jar RECORD-FILE [COMMENTS-FILE]");
            System.exit(2);
        }
        try {
            List<String> record = Files.readAllLines(Path.of(args[0]), StandardCharsets.UTF_8);
            List<String> comments = args.length == 2 ? Files.readAllLines(Path.of(args[1]), StandardCharsets.UTF_8) : null;
            Audit.Report report = Audit.check(record, comments);
            Audit.describe(report, Path.of(args[0]).getFileName().toString()).forEach(System.out::println);
            System.exit(report.ok() ? 0 : 1);
        } catch (java.io.IOException | java.io.UncheckedIOException e) {
            System.err.println("cannot read the files: " + e.getMessage());
            System.exit(2);
        }
    }
}
