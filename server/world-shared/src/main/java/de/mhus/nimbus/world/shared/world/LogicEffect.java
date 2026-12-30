package de.mhus.nimbus.world.shared.world;

import java.util.HashMap;
import java.util.Map;
import lombok.AllArgsConstructor;
import lombok.Builder;
import lombok.Data;
import lombok.NoArgsConstructor;

/**
 * Embedded effect definition within a WLogicRule.
 * Each effect references a LogicEffectHandler by type and provides parameters.
 */
@Data
@Builder
@NoArgsConstructor
@AllArgsConstructor
public class LogicEffect {

    /** Parameter of all effects: seconds to wait before the effect is executed. */
    public static final String DELAY = "delay";

    /**
     * Effect handler type, e.g. "state_update", "LogicBlockStatus".
     */
    private String type;

    /**
     * Handler-specific parameters.
     */
    private Map<String, String> parameters;

    /** Parameters for the handler, without those that are common to all effects. */
    public Map<String, String> handlerParameters() {
        Map<String, String> handled = parameters == null ? new HashMap<>() : new HashMap<>(parameters);
        handled.remove(DELAY);
        return handled;
    }
}
