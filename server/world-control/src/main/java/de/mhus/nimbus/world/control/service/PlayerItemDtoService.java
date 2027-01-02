package de.mhus.nimbus.world.control.service;

import de.mhus.nimbus.generated.types.Item;
import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.dto.PlayerItemDto;
import de.mhus.nimbus.world.shared.gameplay.ActiveEffect;
import de.mhus.nimbus.world.shared.gameplay.AreaTiming;
import de.mhus.nimbus.world.shared.gameplay.DamageType;
import de.mhus.nimbus.world.shared.gameplay.Hands;
import de.mhus.nimbus.world.shared.gameplay.ItemValues;
import de.mhus.nimbus.world.shared.gameplay.WeaponRange;
import de.mhus.nimbus.world.shared.gameplay.WeaponUtil;
import de.mhus.nimbus.world.shared.region.ItemIds;
import de.mhus.nimbus.world.shared.region.RItemService;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.function.Function;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.apache.commons.lang3.Strings;
import org.springframework.stereotype.Service;

/**
 * Prepares the items of a backpack, a chest or a trader for the panels of the player.
 */
@Service
@RequiredArgsConstructor
public class PlayerItemDtoService {

    private static final String PARAMETER_WEARING_SLOT = "wearingSlot";
    private static final String PARAMETER_SHORTCUT = "shortcut";
    private static final String STAT_RESISTANCE = "resistance.";
    private static final String SUFFIX_MAX = ".max";

    private final RItemService playerItemService;

    /** @param amounts amount by item id, as in a backpack */
    public List<PlayerItemDto> ofBackpack(WorldId worldId, Map<String, Integer> amounts) {
        if (amounts == null) return List.of();
        return amounts.entrySet().stream()
                .map(entry -> of(worldId, entry.getKey(), entry.getValue()))
                .toList();
    }

    public List<PlayerItemDto> ofChest(WorldId worldId, Collection<ItemRef> refs) {
        if (refs == null) return List.of();
        return refs.stream().map(ref -> of(worldId, ref)).toList();
    }

    public PlayerItemDto of(WorldId worldId, ItemRef ref) {
        return of(ref, playerItemService.resolve(worldId, ref.getItemId()).orElse(null));
    }

    /** @param item data of the item, null if it is unknown */
    public PlayerItemDto of(ItemRef ref, WItem item) {
        PlayerItemDto dto = of(ref.getItemId(), ref.getAmount(), item);
        return dto.toBuilder()
                .title(item == null ? StringUtils.defaultIfBlank(ref.getName(), dto.title()) : dto.title())
                .texture(StringUtils.defaultIfBlank(ref.getTexture(), dto.texture()))
                .build();
    }

    public PlayerItemDto of(WorldId worldId, String itemId, int amount) {
        return of(itemId, amount, playerItemService.resolve(worldId, itemId).orElse(null));
    }

    /** @param item data of the item, null if it is unknown */
    public PlayerItemDto of(String itemId, int amount, WItem item) {
        var dto = PlayerItemDto.builder()
                .itemId(itemId)
                .title(ItemIds.templateOf(itemId))
                .amount(amount)
                .stacked(!ItemIds.isInstance(itemId) && !RItemService.isUnique(item))
                .values(values(item));
        if (item == null) return dto.build();
        dto.condition(item.getCondition());

        Item data = item.getPublicData();
        if (data == null) return dto.build();
        String wearingSlot = parameter(data, PARAMETER_WEARING_SLOT);
        return dto.title(StringUtils.firstNonBlank(data.getTitle(), item.templateName(), itemId))
                .itemType(StringUtils.firstNonBlank(data.getItemType(), data.getType()))
                .texture(StringUtils.trimToNull(data.getTexture()))
                .description(StringUtils.trimToNull(data.getDescription()))
                .wearableSlots(wearingSlot == null ? null : List.of(wearingSlot))
                .twoHanded(Hands.isTwoHanded(item))
                .shortcut(Boolean.parseBoolean(parameter(data, PARAMETER_SHORTCUT)))
                .build();
    }

    private static PlayerItemDto.Values values(WItem item) {
        Map<String, Double> effects = ItemValues.effects(item);
        List<ActiveEffect> useEffects = ItemValues.useEffects(item);
        useEffects.forEach(effect -> effects.merge(effect.getStat(), effect.getValue(), Double::sum));
        double seconds = useEffects.stream()
                .mapToDouble(ActiveEffect::getMaxDuration)
                .max()
                .orElse(0);
        Map<String, Double> resistances = new TreeMap<>();
        effects.forEach((stat, value) -> {
            if (stat.startsWith(STAT_RESISTANCE)) resistances.put(stat.substring(STAT_RESISTANCE.length()), value);
        });
        WeaponRange range = ItemValues.isWeapon(item) ? WeaponRange.of(item) : new WeaponRange(0, 0, 0);
        AreaTiming area = AreaTiming.of(item);
        Map<String, Double> costs = new LinkedHashMap<>();
        ItemValues.costs(item).forEach(cost -> costs.merge(cost.vital(), cost.amount(), Double::sum));
        return PlayerItemDto.Values.builder()
                .damage(byType(effects, DamageType::damageStat))
                .accuracy(best(effects, "physical.accuracy", "magical.accuracy"))
                .critChance(effects.get("critChance"))
                .rangeMin(positive(range.min()))
                .range(positive(range.max()))
                .rangeFalloff(positive(range.falloff()))
                .areaRadius(positive(WeaponUtil.getAreaRadius(item)))
                .areaDelay(positive(area.delay()))
                .areaDuration(positive(area.duration()))
                .areaInterval(area.duration() > 0 ? area.interval() : null)
                .defense(byType(effects, DamageType::defenseStat))
                .evasion(best(effects, "physical.evasion", "magical.evasion"))
                .resistances(resistances.isEmpty() ? null : resistances)
                .hitEffects(hitEffects(item))
                .damagePercent(byType(effects, type -> type.damageStat() + "Percent"))
                .maxVitals(maxVitals(effects))
                .shape(effects.containsKey(ActiveEffect.STAT_SHAPE) ? true : null)
                .costs(costs.isEmpty() ? null : costs)
                .seconds(positive(seconds))
                .build();
    }

    /** @return null if there is none, so it is left out of the JSON */
    private static Map<String, Double> maxVitals(Map<String, Double> effects) {
        Map<String, Double> maxVitals = new TreeMap<>();
        effects.forEach((stat, value) -> {
            if (stat.endsWith(SUFFIX_MAX)) maxVitals.put(Strings.CS.removeEnd(stat, SUFFIX_MAX), value);
        });
        return maxVitals.isEmpty() ? null : maxVitals;
    }

    private static List<PlayerItemDto.HitEffect> hitEffects(WItem item) {
        List<PlayerItemDto.HitEffect> hitEffects = ActiveEffect.parseAll(WeaponUtil.getHitEffects(item), null).stream()
                .filter(effect -> !effect.isPermanent() && !effect.isInstant())
                .map(effect -> new PlayerItemDto.HitEffect(
                        effect.getStat(), effect.getValue(), effect.getMaxDuration(), effect.getProbability()))
                .toList();
        return hitEffects.isEmpty() ? null : hitEffects;
    }

    /** @return null if there is none, so it is left out of the JSON */
    private static Map<String, Double> byType(Map<String, Double> effects, Function<DamageType, String> stat) {
        Map<String, Double> values = new LinkedHashMap<>();
        for (DamageType type : DamageType.values()) {
            Double value = effects.get(stat.apply(type));
            if (value != null) values.put(type.getId(), value);
        }
        return values.isEmpty() ? null : values;
    }

    private static Double positive(double value) {
        return value > 0 ? value : null;
    }

    private static Double best(Map<String, Double> effects, String... stats) {
        return Stream.of(stats)
                .map(effects::get)
                .filter(Objects::nonNull)
                .max(Double::compare)
                .orElse(null);
    }

    private static String parameter(Item data, String name) {
        return data.getParameters() == null
                ? null
                : StringUtils.trimToNull(data.getParameters().get(name));
    }
}
