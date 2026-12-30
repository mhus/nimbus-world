package de.mhus.nimbus.world.life.logic;

import de.mhus.nimbus.world.shared.world.LogicStateExpression;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Effect handler that updates flags in the current context.
 * Parameters are key-value pairs (String -> String) to set on the state map.
 * Values are auto-parsed: "true"/"false" -> Boolean, numeric -> Number, else String.
 *
 * Keys follow package scoping:
 *   "flag1"           -> resolved to "{rulePackage}.flag1" (shorthand)
 *   "otherPkg.flag2"  -> fully qualified cross-package access
 *
 * Example parameters: {"doorOpen": "true", "quest.completed": "true"}
 */
@Component
@Slf4j
public class LogicStateUpdateHandler implements LogicEffectHandler {

    public static final String TYPE = "state_update";

    @Override
    public Set<String> execute(Map<String, String> parameters, LogicContext context) {
        Set<String> changed = new HashSet<>();
        LogicStateMap flags = context.getFlags();
        String rulePackage = context.getRulePackage() != null ? context.getRulePackage() : "default";

        for (Map.Entry<String, String> entry : parameters.entrySet()) {
            String key = entry.getKey();
            Object newValue = LogicStateExpression.parseValue(entry.getValue());

            // Resolve package: "flag1" -> "rulePackage.flag1", "pkg.flag" stays as-is
            String qualifiedKey = LogicStateExpression.qualifyKey(key, rulePackage);

            Object oldValue = flags.getQualified(qualifiedKey);

            if (!Objects.equals(oldValue, newValue)) {
                flags.putQualified(qualifiedKey, newValue);
                changed.add(qualifiedKey);
                log.debug("state_update: {} = {} (was {})", qualifiedKey, newValue, oldValue);
            }
        }
        return changed;
    }

    @Override
    public String getType() {
        return TYPE;
    }
}
