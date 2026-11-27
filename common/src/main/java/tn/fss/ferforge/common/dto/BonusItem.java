package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/** An optional bonus box of a grid; a ticked box needs a one-line justification (design section 10). */
public record BonusItem(String id, String label, String labelFr) implements Serializable {}
