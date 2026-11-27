package tn.fss.ferforge.common.dto;

import java.io.Serializable;

/** A team as the apps show it: its id in the record and its display name. */
public record TeamView(String id, String name) implements Serializable {}
