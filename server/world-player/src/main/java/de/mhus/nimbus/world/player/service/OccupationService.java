package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.generated.types.EntityModel;
import de.mhus.nimbus.generated.types.ItemBlockRef;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.player.session.SessionClosedConsumer;
import de.mhus.nimbus.world.shared.redis.EntityStatusPublisher;
import de.mhus.nimbus.world.shared.world.ItemPlacementService;
import de.mhus.nimbus.world.shared.world.WEntityModelService;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Service for managing player overlay models (occupation, mounts and other shapes).
 *
 * Handles three scenarios:
 * 1. Occupation: Player interacts with a placed WItemPosition that has an overlayModelId.
 *    The item disappears from the world, and the player's entity renders the overlay model.
 *    On release, a new WItemPosition is created at the player's current position.
 *
 * 2. Backpack mount: Player activates an item from backpack that has an overlayModelId.
 *    No world item involved — just overlay model on the player entity.
 *
 * 3. Shape: An effect lets the player look like another entity for a while. It does not end a mount and is not ended by
 *    it, as long as both are active the mount is shown.
 */
@Service
@Slf4j
@RequiredArgsConstructor
public class OccupationService implements SessionClosedConsumer {

    private final ItemPlacementService itemPlacementService;
    private final WEntityModelService entityModelService;
    private final EntityStatusPublisher entityStatusPublisher;
    private final ClientService clientService;
    private final PlayerService playerService;

    /**
     * Start occupation from a placed world item (WItemPosition).
     * The item must have an 'overlayModelId' parameter in its publicData or item definition.
     *
     * @param session     Player session
     * @param itemId      Item ID of the WItemPosition to occupy, the closest one is taken
     * @param overlayModelId EntityModel ID to use as overlay
     * @return true if occupation started successfully
     */
    public boolean occupyFromItem(PlayerSession session, String itemId, String overlayModelId) {
        if (!session.isAuthenticated()) {
            log.warn("Occupation attempt from unauthenticated session");
            return false;
        }
        if (session.getOccupiedItemId() != null) {
            log.warn("Player {} already in occupation, cannot occupy again", session.getEntityId());
            clientService.sendSystemNotification(session, "Occupation", "Already in an occupation. Release first.");
            return false;
        }
        if (StringUtils.isBlank(overlayModelId)) {
            log.warn("No overlayModelId provided for occupation");
            return false;
        }

        var worldId = session.getWorldId();

        // Validate entity model exists and has overlayMovement config
        var modelOpt = entityModelService.findByModelId(worldId, overlayModelId);
        if (modelOpt.isEmpty()) {
            log.warn("EntityModel not found for occupation: worldId={}, modelId={}", worldId, overlayModelId);
            clientService.sendSystemNotification(session, "Occupation", "Model not found.");
            return false;
        }
        EntityModel entityModel = modelOpt.get().getPublicData();
        if (entityModel == null || entityModel.getOverlayMovement() == null) {
            log.warn("EntityModel {} has no overlayMovement config", overlayModelId);
            clientService.sendSystemNotification(session, "Occupation", "This model cannot be used as overlay.");
            return false;
        }

        // The item disappears from the world. Its full data is kept, so it can be recreated
        // faithfully (texture/scale/title/...) on release or disconnect.
        ItemBlockRef occupiedRef = itemPlacementService
                .removeNearest(worldId, itemId, session.getLastPosition(), session.getEpoch())
                .orElse(null);
        if (occupiedRef == null) {
            log.warn("Failed to remove WItemPosition: worldId={}, itemId={}", worldId, itemId);
            clientService.sendSystemNotification(session, "Occupation", "Item not found in world.");
            return false;
        }

        // Set occupation state on session
        session.setOccupiedItemId(itemId);
        session.setOccupiedItemRef(occupiedRef);
        session.setOccupiedModelId(overlayModelId);

        // Broadcast entity update: player now has overlay model
        broadcastPlayerOverlayUpdate(session, overlayModelId);

        log.info("Player {} occupied item {} with model {}", session.getEntityId(), itemId, overlayModelId);
        return true;
    }

    /**
     * Start overlay from backpack item (no world item involved).
     *
     * @param session        Player session
     * @param overlayModelId EntityModel ID to use as overlay
     * @return true if overlay started successfully
     */
    public boolean activateBackpackOverlay(PlayerSession session, String overlayModelId) {
        if (!session.isAuthenticated()) return false;
        if (session.getOccupiedModelId() != null) {
            clientService.sendSystemNotification(session, "Overlay", "Already active. Release first.");
            return false;
        }
        if (StringUtils.isBlank(overlayModelId)) return false;

        var worldId = session.getWorldId();
        var modelOpt = entityModelService.findByModelId(worldId, overlayModelId);
        if (modelOpt.isEmpty()
                || modelOpt.get().getPublicData() == null
                || modelOpt.get().getPublicData().getOverlayMovement() == null) {
            clientService.sendSystemNotification(session, "Overlay", "Model not found or not an overlay model.");
            return false;
        }

        session.setOccupiedItemId(null); // no world item
        session.setOccupiedModelId(overlayModelId);

        broadcastPlayerOverlayUpdate(session, overlayModelId);

        log.info("Player {} activated backpack overlay model {}", session.getEntityId(), overlayModelId);
        return true;
    }

    /**
     * Release current occupation/overlay.
     * If occupation was from a world item, creates a new WItemPosition at the player's current position.
     *
     * @param session Player session
     * @return true if released successfully
     */
    public boolean release(PlayerSession session) {
        if (!session.isAuthenticated()) return false;
        String occupiedModelId = session.getOccupiedModelId();
        if (occupiedModelId == null) {
            log.debug("Player {} has no active occupation to release", session.getEntityId());
            return false;
        }

        String occupiedItemId = session.getOccupiedItemId();

        // If this was a world item occupation, recreate the WItemPosition at current player position
        if (StringUtils.isNotBlank(occupiedItemId) && !recreateItem(session, occupiedItemId)) {
            clientService.sendSystemNotification(session, "Occupation", "There is no room for it here.");
            return false;
        }

        // Clear occupation state
        session.setOccupiedItemId(null);
        session.setOccupiedItemRef(null);
        session.setOccupiedModelId(null);

        // Broadcast: player has the own model again or the shape that an effect gives
        broadcastPlayerOverlayUpdate(session, session.getOverlayModelId());

        log.info(
                "Player {} released occupation (model={}, item={})",
                session.getEntityId(),
                occupiedModelId,
                occupiedItemId);
        return true;
    }

    /**
     * Change what the player looks like because of an effect. Nothing happens if it is the same as before.
     *
     * @param modelId EntityModel ID, null for the own model
     */
    public void setShape(PlayerSession session, String modelId) {
        if (Objects.equals(modelId, session.getShapeModelId())) return;
        String formerModelId = session.getOverlayModelId();
        session.setShapeModelId(modelId);
        if (!Objects.equals(formerModelId, session.getOverlayModelId())) {
            broadcastPlayerOverlayUpdate(session, session.getOverlayModelId());
        }
        log.info("Player {} has the shape of {}", session.getEntityId(), modelId);
    }

    /**
     * Check if session has an active overlay.
     */
    public boolean hasActiveOverlay(PlayerSession session) {
        return session.getOccupiedModelId() != null;
    }

    /**
     * Get the active overlay model ID for a session.
     */
    public String getActiveOverlayModelId(PlayerSession session) {
        return session.getOccupiedModelId();
    }

    private void broadcastPlayerOverlayUpdate(PlayerSession session, String overlayModelId) {
        String entityId = session.getEntityId();
        String worldId = session.getWorldId().getId();

        // 1. Send command to own client for local overlay handling (model swap, physics override)
        if (overlayModelId != null) {
            clientService.sendCommand(session, "overlayModel", List.of(overlayModelId));
        } else {
            clientService.sendCommand(session, "overlayModel", List.of());
        }

        // 2. Broadcast entity status update to all other nearby clients (remote rendering)
        Map<String, Object> statusFields =
                Map.of("overlayModel", overlayModelId != null ? overlayModelId : "", "overlayModelModifier", Map.of());
        entityStatusPublisher.publishStatusUpdate(worldId, entityId, statusFields, session.getSessionId());
    }

    /**
     * Put the occupied item back into the world with all its data (texture/scale/title/...), where the player is. If
     * that is not known or not possible, where it was taken from.
     */
    private boolean recreateItem(PlayerSession session, String itemId) {
        ItemBlockRef ref = session.getOccupiedItemRef();
        Vector3 origin = ref.getPosition();
        ref.setName(itemId);
        return Stream.of(Optional.ofNullable(session.getLastPosition()), Optional.of(origin))
                .flatMap(Optional::stream)
                .anyMatch(position -> putIntoWorld(session, ref, position));
    }

    private boolean putIntoWorld(PlayerSession session, ItemBlockRef ref, Vector3 position) {
        ref.setPosition(position);
        try {
            itemPlacementService.putOnTop(session.getWorldId(), ref, session.getEpoch());
            log.info("Recreated occupied item {} at {} for player {}", ref.getName(), position, session.getEntityId());
            return true;
        } catch (RuntimeException e) {
            log.error(
                    "Failed to recreate occupied item {} at {} for player {}",
                    ref.getName(),
                    position,
                    session.getEntityId(),
                    e);
            return false;
        }
    }

    // --- SessionClosedConsumer ---

    /**
     * On disconnect, place any occupied world item back so it is not lost when the
     * (in-memory) session ends.
     */
    @Override
    public void onSessionClosed(PlayerSession session) {
        if (session.getOccupiedModelId() != null) {
            release(session);
        }
    }
}
