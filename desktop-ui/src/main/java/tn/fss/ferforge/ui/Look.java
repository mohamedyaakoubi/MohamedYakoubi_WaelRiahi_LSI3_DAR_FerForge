package tn.fss.ferforge.ui;

import atlantafx.base.theme.PrimerDark;
import atlantafx.base.theme.PrimerLight;
import java.util.Objects;
import javafx.application.Application;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;

/**
 * The look of the three windows: an AtlantaFX Primer theme (light or dark) with our own colours on
 * top, set in one style sheet ({@code ferforge.css}). The light theme is the default; a dark theme
 * is a comfort setting, chosen with {@link #themeSwitch}, or at start with {@code FERFORGE_THEME=dark}.
 */
public final class Look {

    private static final String STYLESHEET = "/tn/fss/ferforge/ui/ferforge.css";

    private Look() {}

    /** Whether the environment asks for the dark theme at start. */
    public static boolean darkAtStart() {
        return "dark".equalsIgnoreCase(System.getenv("FERFORGE_THEME"));
    }

    /** Puts the theme and our style sheet on a scene. Safe to call again to switch theme. */
    public static void install(Scene scene, boolean dark) {
        Application.setUserAgentStylesheet(
                (dark ? new PrimerDark().getUserAgentStylesheet() : new PrimerLight().getUserAgentStylesheet()));
        String url = Objects.requireNonNull(Look.class.getResource(STYLESHEET), STYLESHEET).toExternalForm();
        if (!scene.getStylesheets().contains(url)) {
            scene.getStylesheets().add(url);
        }
        var classes = scene.getRoot().getStyleClass();
        classes.remove("dark");
        if (dark) {
            classes.add("dark");
        }
    }

    /** A switch for the dark theme. It keeps the person's choice until they change it. */
    public static ToggleButton themeSwitch(Scene scene, boolean dark) {
        ToggleButton button = new ToggleButton("Dark theme");
        button.setSelected(dark);
        button.setFocusTraversable(true);
        button.selectedProperty().addListener((obs, was, now) -> install(scene, now));
        return button;
    }

    /** A small status label: a short text on a tinted box. */
    public static Label chip(String text, Tone tone) {
        Label chip = new Label();
        chip.getStyleClass().add("chip");
        setChip(chip, text, tone);
        return chip;
    }

    /** Changes the text and tone of a chip made by {@link #chip}. */
    public static void setChip(Label chip, String text, Tone tone) {
        chip.setText(text);
        chip.getStyleClass().removeIf(c -> c.startsWith("tone-"));
        chip.getStyleClass().add(tone.styleClass());
    }

    /** Sets the tone class on any label, replacing an earlier tone. */
    public static void setTone(javafx.scene.Node node, Tone tone) {
        node.getStyleClass().removeIf(c -> c.startsWith("tone-"));
        node.getStyleClass().add(tone.styleClass());
    }
}
