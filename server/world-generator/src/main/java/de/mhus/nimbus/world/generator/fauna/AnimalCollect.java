package de.mhus.nimbus.world.generator.fauna;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.world.shared.layer.CollectRule;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.apache.commons.lang3.StringUtils;

/**
 * What players get from an animal.
 *
 * @param reward   while it is alive, e.g. wool, see {@link CollectRule}. Null for nothing
 * @param cooldown seconds until the same animal gives something again, null for the default
 * @param loot     for each attacker once it is dead, null for the reward
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record AnimalCollect(String reward, Integer cooldown, String loot) {

    /** @throws IllegalArgumentException if a value is wrong */
    Set<String> items() {
        Set<String> items = new HashSet<>();
        if (StringUtils.isNotBlank(reward)) {
            items.addAll(CollectRule.itemsOf(new CollectRule(reward, cooldown, null).reward()));
        }
        if (StringUtils.isNotBlank(loot)) {
            items.addAll(CollectRule.itemsOf(loot));
        }
        return items;
    }

    Map<String, String> toServerInfo() {
        Map<String, String> info = new HashMap<>();
        if (StringUtils.isNotBlank(reward)) {
            info.putAll(new CollectRule(reward, cooldown, null).toServerInfo());
        }
        if (StringUtils.isNotBlank(loot)) {
            info.put(CollectRule.PARAM_LOOT, loot);
        }
        return info;
    }
}
