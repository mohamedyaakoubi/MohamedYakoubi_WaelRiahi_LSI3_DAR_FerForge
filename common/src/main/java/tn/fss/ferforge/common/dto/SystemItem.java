package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/**
 * Points the system fills in instead of a reviewer, for example "submitted on time" in the course
 * grid: the organizer marks each team, and the team gets the maximum or nothing.
 */
public record SystemItem(String id, String label, String labelFr, int maxTenths) implements Serializable {}
