package de.mhus.nimbus.world.control.service;

import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.shared.user.ActorRoles;
import de.mhus.nimbus.world.shared.access.AccessService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.world.WWorld;
import de.mhus.nimbus.world.shared.world.WWorldInstance;
import de.mhus.nimbus.world.shared.world.WWorldInstanceService;
import de.mhus.nimbus.world.shared.world.WorldInstanceType;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/**
 * Finds the world, or the instance of it, a teleported player arrives in.
 *
 * <p>A world and its zones are one instance: who goes from "ymir:Mist::abc" to the zone "ymir:Mist:cave" arrives in
 * "ymir:Mist:cave:abc", and the same way back.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class TeleportWorldService {

    private final WWorldInstanceService instanceService;
    private final RCharacterService characterService;
    private final AccessService accessService;

    /**
     * @param current     world or instance the player leaves
     * @param target      world the teleport leads to, with an instance on the way back
     * @param targetWorld the same without the instance
     * @param actor       role of the player
     * @return world or instance the player arrives in, the player is active in it
     */
    public WorldId enter(WorldId current, WorldId target, WWorld targetWorld, PlayerId player, String actor) {
        WorldId world = target.toBaseWorldId();
        WorldId entered = stay(current, world, player)
                .or(() -> goBack(target, targetWorld, player))
                .orElseGet(() -> create(world, targetWorld, player, actor));
        accessService.notifyWorldActive(entered.getId());
        return entered;
    }

    private Optional<WorldId> stay(WorldId current, WorldId world, PlayerId player) {
        if (!current.isInstance() || !current.isSameMainWorld(world)) {
            return Optional.empty();
        }
        if (current.isEditorInstance()) {
            return Optional.of(world.toWorldWithInstance(current.getInstance()));
        }
        return instanceService
                .findByInstanceIdWithValidation(current.getId())
                .map(instance -> join(instance, world, player));
    }

    /** The instance the player came from can be gone, or closed for the player. */
    private Optional<WorldId> goBack(WorldId target, WWorld targetWorld, PlayerId player) {
        if (!target.isInstance() || target.isEditorInstance()) {
            return Optional.empty();
        }
        return instanceService
                .findByInstanceIdWithValidation(target.getId())
                .filter(instance -> accessService.mayEnter(instance, player.getId(), targetWorld))
                .map(instance -> join(instance, target, player));
    }

    private WorldId join(WWorldInstance instance, WorldId world, PlayerId player) {
        // The session of the world the player leaves has signed off from the instance
        instanceService.addActivePlayerAtomic(instance.getInstanceId(), player.getId());
        return instance.addressIn(world);
    }

    private WorldId create(WorldId world, WWorld targetWorld, PlayerId player, String actor) {
        boolean instances =
                targetWorld.getInstanceType() != null && targetWorld.getInstanceType() != WorldInstanceType.NONE;
        if (!instances || !ActorRoles.PLAYER.name().equals(actor)) {
            return world;
        }
        RCharacter character = characterService
                .getCharacter(player.getUserId(), targetWorld.getRegionId(), player.getCharacterId())
                .orElseThrow(() -> new IllegalArgumentException("Character not found"));
        WWorldInstance instance = instanceService.createInstanceForPlayer(
                world.getId(),
                targetWorld.getPublicData() == null
                        ? ""
                        : targetWorld.getPublicData().getTitle(),
                player.getId(),
                character.getPublicData().getTitle());
        log.info("Created instance for teleport: instanceId={}, player={}", instance.getInstanceId(), player.getId());
        return instance.addressIn(world);
    }
}
