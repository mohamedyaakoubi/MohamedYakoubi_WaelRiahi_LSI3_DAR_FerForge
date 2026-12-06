package tn.fss.ferforge.load;

import java.nio.file.Path;
import tn.fss.ferforge.common.rmi.RmiTimeouts;
import tn.fss.ferforge.common.security.SerialFilters;

/**
 * The load tool's entry (design N1, N2; docs/load-test.md):
 * <pre>
 * judges          many judges in this process (LoadJudges)
 * viewers         many WebSocket viewers in this process (LoadViewers)
 * reset-probe     timed read calls while the server restarts (ResetProbe)
 * report FOLDER   the numbers from every log in the folder (LoadReport)
 * </pre>
 * Settings come from the environment; codes are read from the organizer's codes file and never printed.
 */
public final class Load {

    private Load() {}

    public static void main(String[] args) throws Exception {
        SerialFilters.installJvmFilter(); // before any network code (threat model T1)
        RmiTimeouts.install();            // the same call limits as every client program (T93)
        String command = args.length == 0 ? "" : args[0];
        int exit = switch (command) {
            case "judges" -> LoadJudges.run(System.getenv());
            case "viewers" -> LoadViewers.run(System.getenv());
            case "reset-probe" -> ResetProbe.run(System.getenv());
            case "report" -> {
                if (args.length != 2) {
                    System.err.println("report FOLDER");
                    yield 2;
                }
                LoadReport.main(Path.of(args[1]));
                yield 0;
            }
            default -> {
                System.err.println("commands: judges, viewers, reset-probe, report FOLDER");
                yield 2;
            }
        };
        System.exit(exit);
    }
}
