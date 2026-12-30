package de.mhus.nimbus.world.life.logic;

import java.util.List;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Request DTO for Logic Machine event processing.
 * Contains SpEL assignment expressions to evaluate.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LogicEvent {

    private String worldId;

    /**
     * Ordered SpEL assignment expressions to evaluate.
     * Example: ["state.pkg.key1 = !state.pkg.key1", "state.pkg.counter = state.pkg.counter + 1"]
     */
    private List<String> eval;

    /**
     * Optional qualified SpEL expression, nothing is evaluated if it is false.
     */
    private String condition;

    /**
     * Meta/debug info about the event source (e.g. playerId, entityId).
     */
    private String source;

    /**
     * Optional additional metadata for debugging.
     */
    private Map<String, String> meta;
}
