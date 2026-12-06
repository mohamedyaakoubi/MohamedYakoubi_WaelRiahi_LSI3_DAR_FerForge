package tn.fss.ferforge.server;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;

/**
 * Threat model T17 and T80, ASVS v5.0.0-15.1.2: what the build pulls in cannot change under us. CI
 * actions are pinned by commit, base images by digest, the CI token may only read, and every
 * dependency version is written in the parent build file.
 */
class SupplyChainPinsTest {

    private static final Path ROOT = Path.of("..");
    private static final Pattern USES = Pattern.compile("^\\s*-?\\s*uses:\\s*(\\S+)", Pattern.MULTILINE);
    private static final Pattern FROM = Pattern.compile("^FROM\\s+(\\S+)", Pattern.MULTILINE);

    static List<String> unpinnedActions(String workflow) {
        List<String> bad = new ArrayList<>();
        Matcher m = USES.matcher(workflow);
        while (m.find()) {
            if (!m.group(1).matches("[\\w.-]+/[\\w./-]+@[0-9a-f]{40}")) {
                bad.add(m.group(1));
            }
        }
        return bad;
    }

    static List<String> unpinnedImages(String dockerfile) {
        List<String> bad = new ArrayList<>();
        // a multi-stage build names its stages ("FROM image@sha256:... AS base", then "FROM base AS build"):
        // a FROM that names an earlier stage pulls nothing
        List<String> stages = new ArrayList<>();
        Matcher named = Pattern.compile("(?im)^FROM\\s+\\S+\\s+AS\\s+(\\S+)").matcher(dockerfile);
        while (named.find()) {
            stages.add(named.group(1).toLowerCase(java.util.Locale.ROOT));
        }
        Matcher m = FROM.matcher(dockerfile);
        while (m.find()) {
            if (stages.contains(m.group(1).toLowerCase(java.util.Locale.ROOT))) {
                continue;
            }
            if (!m.group(1).matches("\\S+@sha256:[0-9a-f]{64}")) {
                bad.add(m.group(1));
            }
        }
        return bad;
    }

    @Test
    void everyCiActionIsPinnedByCommitAndTheTokenOnlyReads() throws IOException {
        try (Stream<Path> files = Files.list(ROOT.resolve(".github/workflows"))) {
            List<Path> workflows = files.toList();
            assertFalse(workflows.isEmpty());
            for (Path file : workflows) {
                String text = DeploymentExposureTest.read(file);
                assertEquals(List.of(), unpinnedActions(text), file.getFileName().toString());
                assertTrue(text.contains("permissions:\n  contents: read"), file.getFileName() + " limits its token to reading");
                assertFalse(Pattern.compile(":\\s*write").matcher(text).find(), file.getFileName() + " asks for no write right");
            }
        }
    }

    @Test
    void everyBaseImageIsPinnedByDigest() throws IOException {
        try (Stream<Path> files = Files.list(DeploymentExposureTest.DEPLOY)) {
            List<Path> dockerfiles = files.filter(p -> p.getFileName().toString().endsWith("Dockerfile")).toList();
            assertFalse(dockerfiles.isEmpty());
            for (Path file : dockerfiles) {
                assertEquals(List.of(), unpinnedImages(DeploymentExposureTest.read(file)), file.getFileName().toString());
            }
        }
    }

    @Test
    void theChecksCatchATagOrABranch() {
        assertEquals(List.of("actions/checkout@v7"), unpinnedActions("      - uses: actions/checkout@v7\n"));
        assertEquals(List.of("actions/setup-java@main"), unpinnedActions("  - uses: actions/setup-java@main # latest\n"));
        assertEquals(List.of(), unpinnedActions("      - uses: actions/checkout@3d3c42e5aac5ba805825da76410c181273ba90b1 # v7.0.1\n"));
        assertEquals(List.of("eclipse-temurin:25-jre"), unpinnedImages("FROM eclipse-temurin:25-jre\n"));
    }

    @Test
    void noDependencyVersionIsARangeOrASnapshotFromOutside() throws IOException {
        String parent = DeploymentExposureTest.read(ROOT.resolve("pom.xml"));
        Matcher versions = Pattern.compile("<([\\w.-]+)\\.version>([^<]+)</").matcher(parent);
        int count = 0;
        while (versions.find()) {
            count++;
            String v = versions.group(2);
            assertFalse(v.contains("[") || v.contains("(") || v.contains("SNAPSHOT") || v.contains("LATEST") || v.contains("RELEASE"),
                    versions.group(1) + " = " + v);
        }
        assertTrue(count >= 10, "the versions are kept as properties of the parent build file");
    }
}
