package de.mhus.nimbus.world.generator.map;

import de.mhus.nimbus.world.shared.workflow.JournalRecord;
import java.util.List;

/**
 * @param next   index of the first hex in the plan that is not done
 * @param failed hexes that could not be drawn
 */
public record HexMapProgressRecord(int next, List<String> failed) implements JournalRecord {}
