package de.mhus.nimbus.world.player.gameplay.adventure;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.gameplay.GameplayAction;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.ActiveEffect;
import de.mhus.nimbus.world.shared.gameplay.VitalValue;
import de.mhus.nimbus.world.shared.world.WEntity;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import tools.jackson.databind.JsonNode;

/**
 * Buff action that applies instant vital changes and timed max-value buffs.
 *
 * <p>Server parameters:</p>
 * <ul>
 *   <li>thirst=N   - reduce thirst by up to N points</li>
 *   <li>hunger=N   - reduce hunger by up to N points</li>
 *   <li>health=N   - add up to N health points</li>
 *   <li>mana=N     - add up to N mana points</li>
 *   <li>stamina=N  - add up to N stamina points</li>
 *   <li>health_regen=N - add N health/sec regen (timed, requires duration)</li>
 *   <li>mana_regen=N   - add N mana/sec regen (timed, requires duration)</li>
 *   <li>stamina_regen=N - add N stamina/sec regen (timed, requires duration)</li>
 *   <li>max_health=N  - increase max health by N (timed, requires duration)</li>
 *   <li>max_mana=N    - increase max mana by N (timed, requires duration)</li>
 *   <li>max_stamina=N - increase max stamina by N (timed, requires duration)</li>
 *   <li>duration=S    - duration in seconds for timed buffs</li>
 *   <li>effects=...   - any other effects with their own duration, e.g. "resistance.poison:0.5:60"</li>
 *   <li>effect_key=... - buffs with the same key replace each other, default is the item itself</li>
 *   <li>sound=...     - sound to play (default: 'n:audio/actions/eat.ogg')</li>
 *   <li>texture=...   - icon texture for timed effect display</li>
 *   <li>icon=...      - fallback for texture</li>
 * </ul>
 */
@Slf4j
public class BuffAction implements GameplayAction {

    public static final String NAME = "buff";

    private static final List<String> INSTANT_EFFECTS = List.of("thirst", "hunger", "health", "mana", "stamina");

    /** Stats by parameter */
    private static final Map<String, String> TIMED_EFFECTS = Map.of(
            "health_regen", "health.regen",
            "mana_regen", "mana.regen",
            "stamina_regen", "stamina.regen",
            "max_health", "health.max",
            "max_mana", "mana.max",
            "max_stamina", "stamina.max");

    private static final String DEFAULT_SOUND = "n:audio/actions/eat.ogg";

    private final AdventureGameplay adventure;

    public BuffAction(AdventureGameplay adventure) {
        this.adventure = adventure;
    }

    /** An item that is eaten in front of a block does nothing to it */
    @Override
    public boolean usesBlock() {
        return false;
    }

    @Override
    public boolean handleBlockAction(
            PlayerSession session,
            int x,
            int y,
            int z,
            String blockId,
            String groupId,
            String blockAction,
            JsonNode params,
            String userAction,
            String shortcutKey,
            Map<String, String> serverInfo) {
        if (shortcutKey != null) return useShortcutItem(session, shortcutKey, params);
        return applyBuff(session, serverInfo, null, null, describeParams(serverInfo));
    }

    @Override
    public boolean handleEntityAction(
            PlayerSession session,
            WEntity entity,
            String userAction,
            String entityAction,
            String shortcutKey,
            JsonNode params) {
        if (shortcutKey != null) return useShortcutItem(session, shortcutKey, params);
        if (entity == null || entity.getServer() == null) return false;
        return applyBuff(session, entity.getServer(), null, null, describeParams(entity.getServer()));
    }

    @Override
    public boolean handleItemAction(PlayerSession session, WItem item, String itemAction, JsonNode params) {
        Map<String, String> serverParams = item.getServer();
        if (serverParams == null) return false;

        // Resolve item texture for flashImage and effect fallback
        String itemTexture = item.getPublicData() != null ? item.getPublicData().getTexture() : null;

        // Consumed first, without the item there is no effect
        if (!hasEffect(serverParams) || !adventure.getGameplayService().reduceItem(session, item.getName(), 1)) {
            return false;
        }
        String title = item.getPublicData() != null ? item.getPublicData().getTitle() : null;
        return applyBuff(session, serverParams, itemTexture, title, item.templateName());
    }

    @Override
    public boolean handlePlayerAction(
            PlayerSession session,
            String targetEntityId,
            String action,
            String shortcutKey,
            Long timestamp,
            JsonNode params) {
        return useShortcutItem(session, shortcutKey, params);
    }

    /** The player eats or drinks it, no matter what they look at. */
    private boolean useShortcutItem(PlayerSession session, String shortcutKey, JsonNode params) {
        String itemId = adventure.resolveShortcutItemId(session, shortcutKey, params);
        if (itemId == null
                || !(session.getGameplayData() instanceof AdventureData data)
                || data.getCachedItems() == null
                || !adventure.getInventoryHandler().hasItem(data, itemId)) return false;
        WItem item = data.getCachedItems().get(itemId);
        return item != null
                && item.getServer() != null
                && NAME.equals(item.getServer().get("action"))
                && handleItemAction(session, item, NAME, params);
    }

    private static boolean hasEffect(Map<String, String> params) {
        return INSTANT_EFFECTS.stream().anyMatch(key -> parseDouble(params.get(key), 0) > 0)
                || !timedEffects(params, "").isEmpty();
    }

    /** @param source what the buff comes from, the same one again starts anew instead of adding to it */
    private boolean applyBuff(
            PlayerSession session, Map<String, String> params, String itemTexture, String title, String source) {
        if (!(session.getGameplayData() instanceof AdventureData data)) return false;

        String key = StringUtils.defaultIfBlank(params.get("effect_key"), "buff:" + source);

        // Resolve texture: server param "texture" > "icon" > item's own texture
        String texture = params.get("texture");
        if (texture == null || texture.isBlank()) {
            texture = params.get("icon");
        }
        if ((texture == null || texture.isBlank()) && itemTexture != null && !itemTexture.isBlank()) {
            texture = itemTexture;
        }

        boolean applied = false;

        // Instant vital changes
        applied |= applyInstantReduce(data, "thirst", params.get("thirst"));
        applied |= applyInstantReduce(data, "hunger", params.get("hunger"));
        applied |= applyInstantAdd(data, "health", params.get("health"));
        applied |= applyInstantAdd(data, "mana", params.get("mana"));
        applied |= applyInstantAdd(data, "stamina", params.get("stamina"));

        // Everything with a duration
        List<ActiveEffect> effects = timedEffects(params, key);
        if (!effects.isEmpty()) {
            adventure.getEffectHandler().start(session, data, key, effects, texture, title);
            applied = true;
        }

        if (applied) {
            String sound = params.getOrDefault("sound", DEFAULT_SOUND);
            adventure.getClientService().sendCommand(session, "playSound", List.of(sound));

            // Flash the item texture on screen
            if (texture != null && !texture.isBlank()) {
                adventure.getClientService().sendCommand(session, "flashImage", List.of(texture, "500", "0.5"));
            }

            log.info("Applied buff to player {}: {}", session.getEntityId(), describeParams(params));
        }

        return applied;
    }

    private boolean applyInstantReduce(AdventureData data, String vitalType, String valueStr) {
        if (valueStr == null || valueStr.isBlank()) return false;
        double amount = parseDouble(valueStr, 0);
        if (amount <= 0) return false;

        VitalValue vital = data.getVital(vitalType);
        if (vital == null) return false;

        vital.setCurrent(vital.getCurrent() - amount);
        vital.clamp();
        return true;
    }

    private boolean applyInstantAdd(AdventureData data, String vitalType, String valueStr) {
        if (valueStr == null || valueStr.isBlank()) return false;
        double amount = parseDouble(valueStr, 0);
        if (amount <= 0) return false;

        VitalValue vital = data.getVital(vitalType);
        if (vital == null) return false;

        vital.setCurrent(vital.getCurrent() + amount);
        vital.clamp();
        return true;
    }

    private static List<ActiveEffect> timedEffects(Map<String, String> params, String source) {
        List<ActiveEffect> effects = new ArrayList<>();
        double duration = parseDouble(params.get("duration"), 0);
        TIMED_EFFECTS.forEach((param, stat) -> {
            double amount = parseDouble(params.get(param), 0);
            if (amount > 0 && duration > 0) {
                effects.add(ActiveEffect.builder()
                        .source(source)
                        .stat(stat)
                        .value(amount)
                        .duration(duration)
                        .maxDuration(duration)
                        .build());
            }
        });
        ActiveEffect.parseAll(params.get("effects"), source).stream()
                .filter(ActiveEffect::isUsable)
                .forEach(effects::add);
        return effects;
    }

    private String describeParams(Map<String, String> params) {
        var sb = new StringBuilder();
        for (String key : List.of(
                "thirst",
                "hunger",
                "health",
                "mana",
                "stamina",
                "health_regen",
                "mana_regen",
                "stamina_regen",
                "max_health",
                "max_mana",
                "max_stamina",
                "duration",
                "effects")) {
            String val = params.get(key);
            if (val != null && !val.isBlank()) {
                if (!sb.isEmpty()) sb.append(", ");
                sb.append(key).append("=").append(val);
            }
        }
        return sb.toString();
    }

    private static double parseDouble(String value, double defaultValue) {
        if (value == null || value.isBlank()) return defaultValue;
        try {
            return Double.parseDouble(value.trim());
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }
}
