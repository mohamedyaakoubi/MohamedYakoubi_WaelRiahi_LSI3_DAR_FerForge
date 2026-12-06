package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * Threat model T87, T88, T89, T92: the cloud machine's start script and the server image keep the
 * container locked down. These files are not run by the build, so a line removed by mistake would
 * otherwise go unnoticed until the next deployment.
 */
class DeploymentFilesTest {

    private static final Path DEPLOY = Path.of("..", "deploy");

    private static String read(String name) throws IOException {
        return Files.readString(DEPLOY.resolve(name), StandardCharsets.UTF_8);
    }

    /** The server's `docker run` command, from its first line to the image name. */
    private static String serverRun() throws IOException {
        Matcher m = Pattern.compile("docker run -d --name ferforge-server(.*?)\"\\$IMAGE\"", Pattern.DOTALL)
                .matcher(read("vm-startup.sh"));
        assertTrue(m.find(), "the start script runs the server container");
        return m.group(1);
    }

    @Test
    void theServerContainerHasAReadOnlyRootNoCapabilitiesAndNoNewPrivileges() throws IOException {
        String run = serverRun();
        for (String option : List.of("--read-only", "--tmpfs /tmp:", "--cap-drop ALL", "--security-opt no-new-privileges")) {
            assertTrue(run.contains(option), "missing " + option + " (threat model T88)");
        }
    }

    @Test
    void theServerContainerHasMemoryProcessAndLogLimitsAndARestartPolicy() throws IOException {
        String run = serverRun();
        for (String option : List.of("--memory ", "--memory-swap ", "--pids-limit ", "--restart unless-stopped",
                "--log-opt max-size=10m", "--log-opt max-file=3")) {
            assertTrue(run.contains(option), "missing " + option + " (threat model T86, T87)");
        }
    }

    @Test
    void everyContainerOnTheMachineHasItsLogRotated() throws IOException {
        String script = read("vm-startup.sh");
        assertTrue(script.contains("/etc/docker/daemon.json"), "the engine's default log options (T87)");
        assertTrue(script.contains("\"max-size\":\"10m\"") && script.contains("\"max-file\":\"3\""));
    }

    @Test
    void theServerPortsListenOnThePrivateNetworkAddressOnly() throws IOException {
        Matcher ports = Pattern.compile("-p \"([^\"]+)\"").matcher(serverRun());
        int count = 0;
        while (ports.find()) {
            assertTrue(ports.group(1).startsWith("$TS_IP:"), "port published beyond the private network: " + ports.group(1));
            count++;
        }
        assertTrue(count >= 4, "registry, service, broker and presence ports (T92, constraint: never public)");
    }

    @Test
    void theServerImageRunsAsANonRootUserWithAHealthCheckAndExitsOnOutOfMemory() throws IOException {
        String image = read("server.Dockerfile");
        assertTrue(image.contains("USER ferforge"), "not root (T88)");
        assertTrue(image.contains("HEALTHCHECK"), "a hung server shows as unhealthy (T89)");
        assertTrue(image.contains("/dev/tcp/127.0.0.1/1099") && image.contains("/dev/tcp/127.0.0.1/61616"),
                "the health check opens the registry and broker ports");
        assertTrue(image.contains("-XX:+ExitOnOutOfMemoryError"), "a JVM out of memory exits and is restarted, never half alive");
        assertTrue(image.contains("-XX:MaxRAMPercentage="), "the heap follows the container's memory limit");
    }
}
