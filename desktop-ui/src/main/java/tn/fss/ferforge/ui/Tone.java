package tn.fss.ferforge.ui;

/**
 * How a status reads at a glance. The words always say the same thing; the tone only adds a colour,
 * so nobody depends on colour alone.
 */
public enum Tone {
    /** Nothing happened yet, or nothing to do. */
    IDLE("tone-idle"),
    /** Something is going on and needs no action (for example, waiting to be sent). */
    INFO("tone-info"),
    /** All is well (connected, received). */
    OK("tone-ok"),
    /** Look at this soon (a round closed, a wait). */
    WARN("tone-warn"),
    /** Something failed or needs the organizer. */
    BAD("tone-bad");

    private final String styleClass;

    Tone(String styleClass) {
        this.styleClass = styleClass;
    }

    /** The CSS class of this tone in {@code ferforge.css}. */
    public String styleClass() {
        return styleClass;
    }
}
