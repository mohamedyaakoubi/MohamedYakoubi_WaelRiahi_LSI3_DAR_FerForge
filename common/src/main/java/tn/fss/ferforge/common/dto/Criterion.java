package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * One line of a grading grid (design F3): an English label, the grid's original wording (French
 * for the course grid), a maximum and a step, both in tenths of a point (a step of 5 allows half
 * points).
 */
public record Criterion(String id, String label, String labelFr, int maxTenths, int stepTenths) implements Serializable {}
