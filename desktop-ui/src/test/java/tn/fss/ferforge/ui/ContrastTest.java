package tn.fss.ferforge.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

/**
 * N-level check of the look: every text colour sits on its background with a WCAG 2 contrast of at
 * least 7:1 (level AAA for normal text), in the light and the dark theme. The colours are read
 * from {@code ferforge.css}, so the sheet cannot drift from this test. Also keeps the two calm-look
 * rules: the light page is not pure white, and dark body text is not brighter than about 13:1.
 */
class ContrastTest {

    private static final double AAA = 7.0;

    /** Text colour, background colour: the pairs the windows really draw. */
    private static final String[][] PAIRS = {
            {"fg-default", "bg-default"}, {"fg-default", "bg-overlay"}, {"fg-default", "bg-subtle"},
            {"fg-default", "bg-inset"}, {"fg-default", "accent-subtle"},
            {"fg-muted", "bg-default"}, {"fg-muted", "bg-overlay"}, {"fg-muted", "bg-subtle"}, {"fg-muted", "bg-inset"},
            {"fg-subtle", "bg-default"}, {"fg-subtle", "bg-inset"}, {"fg-subtle", "bg-overlay"},
            {"accent-fg", "bg-default"}, {"accent-fg", "bg-overlay"}, {"accent-fg", "accent-subtle"},
            {"danger-fg", "bg-default"}, {"danger-fg", "bg-overlay"}, {"danger-fg", "danger-subtle"},
            {"warning-fg", "bg-default"}, {"warning-fg", "bg-overlay"}, {"warning-fg", "warning-subtle"},
            {"success-fg", "bg-default"}, {"success-fg", "bg-overlay"}, {"success-fg", "success-subtle"},
            {"fg-emphasis", "accent-emphasis"}, {"fg-emphasis", "danger-emphasis"},
    };

    @Test
    void everyTextPairMeetsAaaInTheLightTheme() throws IOException {
        Map<String, String> light = tokens(".root {");
        check("light", light);
    }

    @Test
    void everyTextPairMeetsAaaInTheDarkTheme() throws IOException {
        Map<String, String> dark = new HashMap<>(tokens(".root {"));
        dark.putAll(tokens(".root.dark {"));
        check("dark", dark);
    }

    @Test
    void theLightPageIsNotPureWhiteAndDarkTextIsNotGlaring() throws IOException {
        Map<String, String> light = tokens(".root {");
        assertTrue(!light.get("bg-default").equalsIgnoreCase("#ffffff"));
        assertTrue(!light.get("bg-overlay").equalsIgnoreCase("#ffffff"));
        Map<String, String> dark = new HashMap<>(light);
        dark.putAll(tokens(".root.dark {"));
        double body = ratio(dark.get("fg-default"), dark.get("bg-default"));
        assertTrue(body >= 10 && body <= 13.5, "dark body text contrast " + body);
    }

    @Test
    void theRatioFollowsTheWcagDefinition() {
        assertEquals(21.0, ratio("#000000", "#ffffff"), 0.001);
        assertEquals(1.0, ratio("#777777", "#777777"), 0.001);
    }

    /** Prints every ratio when run with -Dcontrast.print=true, for the hand-over notes. */
    static List<String> report() throws IOException {
        List<String> lines = new ArrayList<>();
        Map<String, String> light = tokens(".root {");
        Map<String, String> dark = new HashMap<>(light);
        dark.putAll(tokens(".root.dark {"));
        for (Map.Entry<String, Map<String, String>> theme : Map.of("light", light, "dark", dark).entrySet()) {
            for (String[] pair : PAIRS) {
                lines.add(String.format("%s %s on %s %.2f", theme.getKey(), pair[0], pair[1],
                        ratio(theme.getValue().get(pair[0]), theme.getValue().get(pair[1]))));
            }
        }
        return lines;
    }

    private static void check(String theme, Map<String, String> colors) {
        for (String[] pair : PAIRS) {
            String fg = colors.get(pair[0]);
            String bg = colors.get(pair[1]);
            assertTrue(fg != null && bg != null, theme + ": missing " + pair[0] + " or " + pair[1]);
            double r = ratio(fg, bg);
            assertTrue(r >= AAA, String.format("%s: %s %s on %s %s is %.2f, under %.1f", theme, pair[0], fg, pair[1], bg, r, AAA));
        }
    }

    private static Map<String, String> tokens(String blockStart) throws IOException {
        String css;
        try (InputStream in = ContrastTest.class.getResourceAsStream("/tn/fss/ferforge/ui/ferforge.css")) {
            css = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
        int start = css.indexOf("\n" + blockStart);
        assertTrue(start >= 0, "block not found: " + blockStart);
        int end = css.indexOf("\n}", start);
        Matcher m = Pattern.compile("-color-([a-z-]+):\\s*(#[0-9a-fA-F]{6});").matcher(css.substring(start, end));
        Map<String, String> found = new HashMap<>();
        while (m.find()) {
            found.put(m.group(1), m.group(2));
        }
        return found;
    }

    static double ratio(String a, String b) {
        double la = luminance(a);
        double lb = luminance(b);
        return (Math.max(la, lb) + 0.05) / (Math.min(la, lb) + 0.05);
    }

    private static double luminance(String hex) {
        double[] c = new double[3];
        for (int i = 0; i < 3; i++) {
            double v = Integer.parseInt(hex.substring(1 + 2 * i, 3 + 2 * i), 16) / 255.0;
            c[i] = v <= 0.03928 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
        }
        return 0.2126 * c[0] + 0.7152 * c[1] + 0.0722 * c[2];
    }
}
