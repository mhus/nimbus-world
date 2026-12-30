package de.mhus.nimbus.world.shared.generator;

import java.util.Map;
import java.util.Set;

/** Everything of a {@link WFlat} that is changed while shaping it. */
public record WFlatState(
        byte[] levels,
        byte[] columns,
        Map<String, String> extraBlocks,
        Map<Integer, WFlat.MaterialDefinition> materials,
        Map<String, Set<String>> groups,
        boolean protectionDisabled) {}
