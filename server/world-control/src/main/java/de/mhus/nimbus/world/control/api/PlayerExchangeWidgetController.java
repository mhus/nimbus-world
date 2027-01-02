package de.mhus.nimbus.world.control.api;

import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.service.ExchangeOffer;
import de.mhus.nimbus.world.control.service.PlayerExchangeService;
import de.mhus.nimbus.world.control.service.PlayerItemDtoService;
import de.mhus.nimbus.world.shared.access.AccessFilterBase;
import de.mhus.nimbus.world.shared.redis.WorldRedisLockService;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.rest.BaseEditorController;
import de.mhus.nimbus.world.shared.sector.RUserService;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.session.SessionCommandTarget;
import de.mhus.nimbus.world.shared.util.ForbiddenWordFilter;
import de.mhus.nimbus.world.shared.world.WChest;
import de.mhus.nimbus.world.shared.world.WChestService;
import de.mhus.nimbus.world.shared.world.WLease;
import de.mhus.nimbus.world.shared.world.WLeaseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import java.time.Duration;
import java.util.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.logging.log4j.util.Strings;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

/**
 * REST Controller for the player exchange widget.
 * Manages P2P item/currency exchange between two players using their transfer chests.
 *
 * Each player has their own WLease(type="player-exchange") storing:
 * - selectedItems: list of itemIds the player wants from the partner's transfer chest
 * - silverOffer / goldOffer: currency the player offers
 * - message: short text message
 * - offerId: identifies the terms, it changes with them
 * - accepted / acceptedOfferId: which offer of the partner the player has accepted
 */
@RestController
@RequestMapping("/control/player/exchange")
@RequiredArgsConstructor
@Slf4j
@Tag(name = "Player Exchange Widget", description = "P2P item and currency exchange")
public class PlayerExchangeWidgetController extends BaseEditorController {

    private final WLeaseService leaseService;
    private final WChestService chestService;
    private final RCharacterService characterService;
    private final PlayerExchangeService exchangeService;
    private final PlayerItemDtoService itemDtoService;
    private final RUserService userService;
    private final SessionCommandService sessionCommandService;
    private final ForbiddenWordFilter forbiddenWordFilter;
    private final WorldRedisLockService redisLockService;

    // --- DTOs ---

    public record UpdateRequest(
            List<ExchangeOffer.SelectedItem> selectedItems, int silverOffer, int goldOffer, String message) {}

    /** @param partnerOfferId the offer of the partner that the player has seen and accepts */
    public record AcceptRequest(
            List<ExchangeOffer.SelectedItem> selectedItems,
            int silverOffer,
            int goldOffer,
            String message,
            String partnerOfferId) {}

    /**
     * Load exchange data: both transfer chests (enriched with item details), currency balances, offer state.
     */
    @GetMapping
    @Operation(summary = "Get exchange widget data")
    public ResponseEntity<?> getExchangeData(HttpServletRequest request, @RequestParam String progressId) {

        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);
        if (userId == null || worldId == null || characterId == null) return bad("Not authenticated");

        String playerName = "@" + userId + ":" + characterId;

        var myLeaseOpt = leaseService.validate(progressId, worldId, playerName, "player-exchange");
        if (myLeaseOpt.isEmpty()) return notFound("Exchange lease not found or access denied");

        WLease myLease = myLeaseOpt.get();
        String partnerEntityId = myLease.getResourceId();
        String partnerLeaseId = (String) myLease.getLeaseData().get("partnerLeaseId");

        if (Strings.isBlank(partnerEntityId) || Strings.isBlank(partnerLeaseId)) {
            return bad("Invalid exchange lease data");
        }

        var partnerLeaseOpt = leaseService.findByLeaseId(partnerLeaseId);
        if (partnerLeaseOpt.isEmpty()) {
            return bad("Partner exchange lease not found — exchange may have been cancelled");
        }
        WLease partnerLease = partnerLeaseOpt.get();

        // Load transfer chests
        var myPlayerId = PlayerId.of(playerName).orElse(null);
        var partnerPlayerId = PlayerId.of(partnerEntityId).orElse(null);
        if (myPlayerId == null || partnerPlayerId == null) return bad("Invalid player ID");

        var parsedWorldId = WorldId.of(worldId).orElse(null);
        if (parsedWorldId == null) return bad("Invalid worldId");

        WChest myChest = chestService.getOrCreateUserTransferChest(worldId, myPlayerId);
        WChest partnerChest = chestService.getOrCreateUserTransferChest(worldId, partnerPlayerId);

        // Currency balances
        var regionId = parsedWorldId.getRegionId();
        var myCharOpt = characterService.findByRegionAndName(regionId, characterId);
        long mySilver = myCharOpt.map(RCharacter::getSilver).orElse(0L);
        var myUser = userService.getByUsername(userId);
        long myGold = myUser.map(u -> u.getGold()).orElse(0L);

        // Build enriched response
        Map<String, Object> result = new LinkedHashMap<>();
        result.put("myLeaseId", myLease.getLeaseId());
        result.put("partnerLeaseId", partnerLeaseId);
        result.put("partnerName", resolveCharacterName(partnerEntityId));

        // Enriched items (with name, texture, description, itemType)
        result.put("myTransferItems", itemDtoService.ofChest(parsedWorldId, myChest.getItems()));
        result.put("partnerTransferItems", itemDtoService.ofChest(parsedWorldId, partnerChest.getItems()));

        // My currency & offer
        result.put("mySilver", mySilver);
        result.put("myGold", myGold);
        ExchangeOffer mine = ExchangeOffer.fromLeaseData(myLease.getLeaseData());
        ExchangeOffer partner = ExchangeOffer.fromLeaseData(partnerLease.getLeaseData());
        result.put("mySilverOffer", mine.silver());
        result.put("myGoldOffer", mine.gold());
        result.put("mySelectedItems", mine.selectedItems());
        result.put("myMessage", mine.message());
        result.put("myAccepted", mine.accepts(partner));

        // Partner offer
        result.put("partnerOfferId", partner.offerId());
        result.put("partnerSilverOffer", partner.silver());
        result.put("partnerGoldOffer", partner.gold());
        result.put("partnerSelectedItems", partner.selectedItems());
        result.put("partnerMessage", partner.message());
        result.put("partnerAccepted", partner.accepts(mine));

        return ResponseEntity.ok(result);
    }

    /**
     * Update my exchange offer: selected items from partner's chest, currency offer, message.
     * New terms have to be accepted by both players again.
     */
    @PostMapping("/update")
    @Operation(summary = "Update exchange offer")
    public ResponseEntity<?> updateOffer(
            HttpServletRequest request, @RequestParam String progressId, @RequestBody UpdateRequest body) {

        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);
        if (userId == null || worldId == null || characterId == null) return bad("Not authenticated");

        String playerName = "@" + userId + ":" + characterId;

        var myLeaseOpt = leaseService.validate(progressId, worldId, playerName, "player-exchange");
        if (myLeaseOpt.isEmpty()) return notFound("Exchange lease not found");

        WLease myLease = myLeaseOpt.get();
        String partnerEntityId = myLease.getResourceId();

        ExchangeOffer offer;
        try {
            offer = ExchangeOffer.fromLeaseData(myLease.getLeaseData())
                    .withTerms(body.selectedItems(), body.silverOffer(), body.goldOffer(), toMessage(body.message()));
        } catch (IllegalArgumentException e) {
            return bad(e.getMessage());
        }
        leaseService.setLeaseDataValues(myLease.getLeaseId(), offer.toLeaseData());

        // Notify partner
        sessionCommandService.sendNotification(
                SessionCommandTarget.PLAYER, partnerEntityId, 1, characterId, "Exchange offer updated");

        log.info(
                "Player {} updated exchange: {} items selected, silver={}, gold={}",
                playerName,
                offer.items().size(),
                offer.silver(),
                offer.gold());
        return ResponseEntity.ok(Map.of("updated", true));
    }

    /**
     * Accept the offer of the partner that the player has seen, together with the own terms. If the own terms are new,
     * the partner has to accept them again. If both have accepted each other's offer, execute the transfer.
     */
    @PostMapping("/accept")
    @Operation(summary = "Accept exchange")
    public ResponseEntity<?> acceptExchange(
            HttpServletRequest request, @RequestParam String progressId, @RequestBody AcceptRequest body) {

        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);
        if (userId == null || worldId == null || characterId == null) return bad("Not authenticated");

        String playerName = "@" + userId + ":" + characterId;

        var myLeaseOpt = leaseService.validate(progressId, worldId, playerName, "player-exchange");
        if (myLeaseOpt.isEmpty()) return notFound("Exchange lease not found");

        WLease myLease = myLeaseOpt.get();
        String partnerLeaseId = (String) myLease.getLeaseData().get("partnerLeaseId");
        String partnerEntityId = myLease.getResourceId();

        var partnerLeaseOpt = leaseService.findByLeaseId(partnerLeaseId);
        if (partnerLeaseOpt.isEmpty()) {
            return bad("Partner exchange lease not found — exchange may have been cancelled");
        }
        ExchangeOffer partnerOffer =
                ExchangeOffer.fromLeaseData(partnerLeaseOpt.get().getLeaseData());
        if (!partnerOffer.offerId().equals(body.partnerOfferId())) {
            return conflict("The partner has changed the offer, please check it again");
        }

        ExchangeOffer stored = ExchangeOffer.fromLeaseData(myLease.getLeaseData());
        ExchangeOffer offer;
        try {
            offer = stored.withTerms(
                            body.selectedItems(), body.silverOffer(), body.goldOffer(), toMessage(body.message()))
                    .accepting(partnerOffer.offerId());
        } catch (IllegalArgumentException e) {
            return bad(e.getMessage());
        }
        leaseService.setLeaseDataValues(myLease.getLeaseId(), offer.toLeaseData());

        // Read again, the partner may have accepted or changed the offer meanwhile
        partnerOffer = leaseService
                .findByLeaseId(partnerLeaseId)
                .map(lease -> ExchangeOffer.fromLeaseData(lease.getLeaseData()))
                .orElse(partnerOffer);
        if (!partnerOffer.accepts(offer)) {
            sessionCommandService.sendNotification(
                    SessionCommandTarget.PLAYER,
                    partnerEntityId,
                    1,
                    characterId,
                    "Exchange accepted — waiting for you");
            return ResponseEntity.ok(Map.of("accepted", true, "completed", false));
        }

        // Both accepted → claim exclusive completion of this exchange pair.
        // A per-pair NX lock guarantees that when both players accept nearly
        // simultaneously only ONE request runs executeTransfer, preventing a
        // double currency/item transfer (double-spend).
        String pairLockKey = "exchange:" + pairLockKey(myLease.getLeaseId(), partnerLeaseId);
        String lockToken = redisLockService.acquireGenericLock(pairLockKey, Duration.ofSeconds(30));
        if (lockToken == null) {
            // The partner's concurrent accept is already completing this exchange.
            return ResponseEntity.ok(Map.of("accepted", true, "completed", false));
        }
        try {
            // Re-read both leases inside the lock: if either is gone the exchange
            // was already completed (leases are released on completion).
            var myFresh = leaseService.findByLeaseId(myLease.getLeaseId());
            var partnerFresh = leaseService.findByLeaseId(partnerLeaseId);
            if (myFresh.isEmpty() || partnerFresh.isEmpty()) {
                return ResponseEntity.ok(Map.of("accepted", true, "completed", false));
            }
            ExchangeOffer myAgreed = ExchangeOffer.fromLeaseData(myFresh.get().getLeaseData());
            ExchangeOffer partnerAgreed =
                    ExchangeOffer.fromLeaseData(partnerFresh.get().getLeaseData());
            if (!myAgreed.accepts(partnerAgreed) || !partnerAgreed.accepts(myAgreed)) {
                return ResponseEntity.ok(Map.of("accepted", true, "completed", false));
            }

            var myPlayerId = PlayerId.of(playerName).orElse(null);
            var partnerPlayerId = PlayerId.of(partnerEntityId).orElse(null);
            if (myPlayerId == null || partnerPlayerId == null) return bad("Invalid player IDs");
            var problem = exchangeService.execute(
                    WorldId.unchecked(worldId), myPlayerId, myAgreed, partnerPlayerId, partnerAgreed);
            if (problem.isPresent()) return bad(problem.get());

            leaseService.release(myLease.getLeaseId());
            leaseService.release(partnerLeaseId);

            sessionCommandService.sendNotification(
                    SessionCommandTarget.PLAYER, partnerEntityId, 1, characterId, "Exchange complete!");
            sessionCommandService.sendNotification(
                    SessionCommandTarget.PLAYER, playerName, 0, "", "Exchange complete!");

            log.info("Exchange completed between {} and {}", playerName, partnerEntityId);
            return ResponseEntity.ok(Map.of("accepted", true, "completed", true));
        } finally {
            redisLockService.releaseGenericLock(pairLockKey, lockToken);
        }
    }

    /**
     * Cancel the exchange. Deletes both leases.
     */
    @PostMapping("/cancel")
    @Operation(summary = "Cancel exchange")
    public ResponseEntity<?> cancelExchange(HttpServletRequest request, @RequestParam String progressId) {

        String userId = (String) request.getAttribute(AccessFilterBase.ATTR_USER_ID);
        String worldId = (String) request.getAttribute(AccessFilterBase.ATTR_WORLD_ID);
        String characterId = (String) request.getAttribute(AccessFilterBase.ATTR_CHARACTER_ID);
        if (userId == null || worldId == null || characterId == null) return bad("Not authenticated");

        String playerName = "@" + userId + ":" + characterId;

        var myLeaseOpt = leaseService.validate(progressId, worldId, playerName, "player-exchange");
        if (myLeaseOpt.isEmpty()) return notFound("Exchange lease not found");

        WLease myLease = myLeaseOpt.get();
        String partnerLeaseId = (String) myLease.getLeaseData().get("partnerLeaseId");
        String partnerEntityId = myLease.getResourceId();

        leaseService.release(myLease.getLeaseId());
        if (partnerLeaseId != null) leaseService.release(partnerLeaseId);

        sessionCommandService.sendNotification(
                SessionCommandTarget.PLAYER, partnerEntityId, 1, characterId, "Exchange cancelled");

        log.info("Player {} cancelled exchange with {}", playerName, partnerEntityId);
        return ResponseEntity.ok(Map.of("cancelled", true));
    }

    // --- Helper methods ---

    private String toMessage(String message) {
        String filtered = forbiddenWordFilter.filter(message != null ? message : "");
        if (filtered.length() > 140) throw new IllegalArgumentException("Message must be 140 characters or less");
        return filtered;
    }

    private String resolveCharacterName(String entityId) {
        if (entityId == null) return null;
        int colonIdx = entityId.indexOf(':');
        if (colonIdx >= 0) return entityId.substring(colonIdx + 1);
        return entityId.startsWith("@") ? entityId.substring(1) : entityId;
    }

    /**
     * Builds a stable lock key for an exchange pair independent of which of the
     * two players calls accept (the ids are sorted), so both concurrent accepts
     * contend for the same lock.
     */
    private static String pairLockKey(String leaseA, String leaseB) {
        return leaseA.compareTo(leaseB) <= 0 ? leaseA + ":" + leaseB : leaseB + ":" + leaseA;
    }
}
