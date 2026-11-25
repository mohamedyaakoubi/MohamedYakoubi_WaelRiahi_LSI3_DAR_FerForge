package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/** Answer to an enrollment request: the judge id bound to the key, or a reason for refusal. */
public record EnrollResult(boolean accepted, String judgeId, String reason) implements Serializable {}
