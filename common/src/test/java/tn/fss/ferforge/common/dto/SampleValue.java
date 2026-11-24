package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/** A value type used only by tests, placed in the allowed package. */
public record SampleValue(String name, long number, byte[] data) implements Serializable {}
