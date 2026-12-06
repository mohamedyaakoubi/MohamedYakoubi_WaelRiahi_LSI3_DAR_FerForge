package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Constraint 11, threat model T1, T21 and T79, ASVS v5.0.0-13.2.4 and 15.2.3: the deployment files
 * never publish a private port to the internet and never loosen a deserialization filter. The
 * machine's own firewall is checked live (T21); this test keeps the files in the repository honest.
 */
class DeploymentExposureTest {

    static final Path DEPLOY = Path.of("..", "deploy");

    /** An address a published port may be bound to: the private network's, or the machine's own loopback. */
    private static final Pattern PRIVATE_BIND = Pattern.compile("(\\$TS_IP|\\$\\{TS_IP\\}|127\\.0\\.0\\.1):\\d+:\\d+(/udp|/tcp)?");
    private static final Pattern DOCKER_RUN = Pattern.compile("docker (container )?(run|create)\\b");
    private static final Pattern PUBLISH = Pattern.compile("(?:^|\\s)(?:-p|--publish)(?:\\s+|=)\"?([^\"\\s]+)\"?");

    static String read(Path file) throws IOException {
        return Files.readString(file, StandardCharsets.UTF_8);
    }

    /** Every value given to {@code -p} or {@code --publish} in the {@code docker run} or {@code docker create} commands of a shell text. */
    static List<String> published(String script) {
        List<String> values = new ArrayList<>();
        for (String command : script.replace("\\\n", " ").split("\n")) {
            String code = command.strip();
            if (code.startsWith("#") || !DOCKER_RUN.matcher(code).find()) {
                continue;
            }
            Matcher m = PUBLISH.matcher(code);
            while (m.find()) {
                values.add(m.group(1));
            }
        }
        return values;
    }

    static List<String> privacyProblems(String script) {
        List<String> problems = new ArrayList<>();
        for (String value : published(script)) {
            if (!PRIVATE_BIND.matcher(value).matches()) {
                problems.add("published on every address: " + value);
            }
        }
        if (Pattern.compile("--net(work)?[= ]host").matcher(script).find()) {
            problems.add("a container shares the machine's network, so every port it opens is public");
        }
        if (script.contains("-P ") || script.contains("--publish-all")) {
            problems.add("every exposed port is published");
        }
        return problems;
    }

    @Test
    void theStartupScriptPublishesEachPortOnThePrivateAddressOnly() throws IOException {
        String script = read(DEPLOY.resolve("vm-startup.sh"));
        List<String> ports = published(script);
        assertEquals(List.of("$TS_IP:1099:1099", "$TS_IP:1100:1100", "$TS_IP:61616:61616", "$TS_IP:9876:9876/udp"), ports,
                "RMI registry, RMI service, JMS broker, UDP presence");
        assertEquals(List.of(), privacyProblems(script));
        assertTrue(script.contains("TS_IP=$(tailscale ip -4)"), "the address is the private network's");
    }

    @Test
    void theCheckFindsEachKindOfMistake() {
        assertEquals(1, privacyProblems("docker run -p 1099:1099 image").size());
        assertEquals(1, privacyProblems("docker run -p \"0.0.0.0:61616:61616\" image").size());
        assertEquals(1, privacyProblems("docker run --publish=9876:9876/udp image").size());
        assertEquals(1, privacyProblems("docker run --network host image").size());
        assertEquals(1, privacyProblems("docker run -P image").size());
        assertEquals(1, privacyProblems("docker run -d \\\n  -p 1099:1099 \\\n  image").size(), "a continued line counts");
        assertEquals(List.of(), privacyProblems("# docker run -p 1099:1099 (a comment)\nmkdir -p /data\n"
                + "docker run -p \"$TS_IP:1099:1099\" -p 127.0.0.1:8080:8080 x"));
    }

    @Test
    void noImageLoosensADeserializationFilterOrOpensADebugPort() throws IOException {
        try (Stream<Path> files = Files.walk(DEPLOY).filter(Files::isRegularFile).filter(f -> !f.toString().contains("__pycache__"))) {
            for (Path file : files.toList()) {
                String text = read(file);
                for (String loosening : List.of("sun.rmi.registry.registryFilter", "sun.rmi.transport.dgcFilter",
                        "-agentlib:jdwp", "com.sun.management.jmxremote", "java.rmi.server.useCodebaseOnly=false")) {
                    assertFalse(text.contains(loosening), file.getFileName() + " sets " + loosening);
                }
                // a filter set on the command line (the Java 8 bridge sets it this way) must still refuse
                // everything it does not name: it ends in !*
                Matcher filter = Pattern.compile("jdk\\.serialFilter=([^\"\\s]*)").matcher(text);
                while (filter.find()) {
                    String value = filter.group(1);
                    assertTrue(value.equals("!*") || value.endsWith(";!*"), file.getFileName() + " sets a filter that lets more through: " + value);
                }
            }
        }
    }
}
