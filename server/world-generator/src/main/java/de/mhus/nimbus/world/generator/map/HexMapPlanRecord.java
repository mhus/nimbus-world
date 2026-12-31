package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.world.shared.workflow.JournalRecord;
import java.util.List;

/** Hexes a workflow draws, like '0;0'. */
public record HexMapPlanRecord(List<String> hexes) implements JournalRecord {}
