package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.world.shared.world.BlockUtil;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import org.apache.commons.lang3.StringUtils;

/**
 * What players get when they collect a thing, and when it is there again. The gameplay reads it from the server info of
 * a block or an entity.
 *
 * @param reward   probability:item:quantity, separated by commas, e.g. '100:apple:1,10:_gold_:5'
 * @param cooldown seconds until it can be collected again, 0 for always, null for the default
 * @param status   status of the block while it is empty, null for the default
 */
public record CollectRule(String reward, Integer cooldown, String status) {

    public static final String ACTION = "collect";
    public static final String EMPTY_STATUS = "empty";
    public static final int DEFAULT_COOLDOWN = 600;

    public static final String PARAM_ACTION = "action";
    public static final String PARAM_REWARD = "collectReward";
    public static final String PARAM_COOLDOWN = "collectCooldown";
    public static final String PARAM_STATUS = "collectStatus";

    /** Reward of a dead entity, for each of its attackers. */
    public static final String PARAM_LOOT = "lootReward";

    private static final Pattern REWARD =
            Pattern.compile("(?<probability>\\d{1,3}):(?<item>[^:,\\s]+):(?<quantity>[1-9]\\d{0,5})");

    /** Rewards that are no item, e.g. _gold_. */
    private static final String SYNTHETIC = "_";

    /** @throws IllegalArgumentException if a value is wrong */
    public CollectRule {
        itemsOf(reward);
        cooldown = cooldown == null ? DEFAULT_COOLDOWN : cooldown;
        if (cooldown < 0) {
            throw new IllegalArgumentException("The cooldown is 0 or more seconds: " + cooldown);
        }
        status = StringUtils.defaultIfBlank(status, EMPTY_STATUS);
        if (BlockUtil.isStatusDefault(status) || !BlockUtil.isStatus(status)) {
            throw new IllegalArgumentException("An empty block needs a status of its own, not " + status);
        }
    }

    /** Names of the items in a reward, without gold and the like. */
    public static Set<String> itemsOf(String reward) {
        List<String> entries = Arrays.stream(StringUtils.split(StringUtils.defaultString(reward), ','))
                .map(String::trim)
                .filter(StringUtils::isNotEmpty)
                .toList();
        if (entries.isEmpty()) {
            throw new IllegalArgumentException("A reward is needed, e.g. '100:apple:1'");
        }
        return entries.stream()
                .map(CollectRule::itemOf)
                .filter(item -> !item.startsWith(SYNTHETIC))
                .collect(Collectors.toSet());
    }

    private static String itemOf(String entry) {
        var matcher = REWARD.matcher(entry);
        if (!matcher.matches() || Integer.parseInt(matcher.group("probability")) > 100) {
            throw new IllegalArgumentException(
                    "Reward has to be probability:item:quantity, e.g. '100:apple:1', but is: " + entry);
        }
        return matcher.group("item");
    }

    public Map<String, String> toServerInfo() {
        Map<String, String> info = new TreeMap<>();
        info.put(PARAM_ACTION, ACTION);
        info.put(PARAM_REWARD, reward);
        info.put(PARAM_COOLDOWN, String.valueOf(cooldown));
        if (!EMPTY_STATUS.equals(status)) {
            info.put(PARAM_STATUS, status);
        }
        return info;
    }

    /** Copy of the block that players can collect. */
    public Block applyTo(Block block) {
        return BlockServerInfoService.withServerInfo(block, toServerInfo(), true);
    }

    static boolean isCollectable(Block block) {
        return block.getMetadata() != null
                && block.getMetadata().getServer() != null
                && ACTION.equals(block.getMetadata().getServer().get(PARAM_ACTION));
    }
}
