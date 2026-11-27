package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * An organizer command (design F1, threat model T15 and T24): a name, its arguments as a JSON
 * object, and a sequence number that must grow, all signed with the organizer's key (see
 * {@code CommandPayload}).
 */
public record SignedCommand(String name, String argsJson, long seq, byte[] signature) implements Serializable {}
