package de.mhus.nimbus.world.player.gameplay.adventure.handler;

import de.mhus.nimbus.world.player.gameplay.AdventureData;
import de.mhus.nimbus.world.player.gameplay.AdventureGameplay;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.gameplay.ActiveEffect;
import de.mhus.nimbus.world.shared.gameplay.ItemValues;
import de.mhus.nimbus.world.shared.gameplay.Paralysis;
import de.mhus.nimbus.world.shared.world.WItem;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;

/**
 * Starts and ends effects of the player and shows them in the client, one icon for each key.
 */
public class EffectHandler {

    private final AdventureGameplay gameplay;

    public EffectHandler(AdventureGameplay gameplay) {
        this.gameplay = gameplay;
    }

    /**
     * Start effects, those with the same key end.
     *
     * @param texture icon, null to show nothing
     * @param title   shown with the icon, may be null
     */
    public void start(
            PlayerSession session,
            AdventureData data,
            String key,
            List<ActiveEffect> effects,
            String texture,
            String title) {
        data.renewEffects(key, effects);
        syncShape(session, data);
        double duration = effects.stream()
                .filter(effect -> !effect.isRemote())
                .mapToDouble(ActiveEffect::getMaxDuration)
                .max()
                .orElse(0);
        if (duration > 0) show(session, key, texture, title, duration);
    }

    /** Show the icon of effects, it replaces the one with the same key. */
    public void show(PlayerSession session, String key, String texture, String title, double seconds) {
        if (StringUtils.isBlank(texture)) return;
        gameplay.getClientService()
                .sendCommand(
                        session,
                        "effect",
                        List.of(
                                "add",
                                texture,
                                String.valueOf((long) (seconds * 1000)),
                                StringUtils.defaultString(title),
                                key));
    }

    /** End what the item has caused, e.g. because it is broken. */
    public void endEffectsOf(PlayerSession session, AdventureData data, WItem item) {
        data.getActiveEffects().stream()
                .filter(effect -> item.getName().equals(ItemValues.itemIdOf(effect)) && effect.getKey() != null)
                .map(ActiveEffect::getKey)
                .distinct()
                .forEach(key -> {
                    data.renewEffects(key, List.of());
                    gameplay.getClientService().sendCommand(session, "effect", List.of("remove", key));
                });
        syncShape(session, data);
    }

    /** End everything that has a duration. */
    public void endAll(PlayerSession session, AdventureData data) {
        data.getActiveEffects().removeIf(effect -> !effect.isPermanent());
        gameplay.getClientService().sendCommand(session, "effect", List.of("clear"));
        syncParalysis(session, data);
        syncShape(session, data);
    }

    /** Let the player look like the effects want it, the own model is back as soon as there is none. */
    public void syncShape(PlayerSession session, AdventureData data) {
        gameplay.getOccupationService().setShape(session, data.getShapeModelId());
    }

    /** Tell the client what the player cannot do, but only if it has changed. */
    public void syncParalysis(PlayerSession session, AdventureData data) {
        Set<Paralysis> paralysis =
                Stream.of(Paralysis.values()).filter(data::isParalyzed).collect(Collectors.toSet());
        if (paralysis.equals(data.getLastParalysis())) return;
        data.setLastParalysis(paralysis);
        gameplay.getClientService()
                .sendCommand(
                        session,
                        "paralyze",
                        List.of(
                                String.valueOf(paralysis.contains(Paralysis.MOVE)),
                                String.valueOf(paralysis.contains(Paralysis.FIGHT))));
    }
}
