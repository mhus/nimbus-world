package de.mhus.nimbus.world.control.service;

import de.mhus.nimbus.generated.types.ItemRef;
import de.mhus.nimbus.shared.types.PlayerId;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.region.RCharacter;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import de.mhus.nimbus.world.shared.sector.RUser;
import de.mhus.nimbus.world.shared.sector.RUserService;
import de.mhus.nimbus.world.shared.world.WChest;
import de.mhus.nimbus.world.shared.world.WChestService;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.BooleanSupplier;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;

/** Executes the exchange of items and currency that two players have agreed on. */
@Service
@RequiredArgsConstructor
@Slf4j
public class PlayerExchangeService {

    private final WChestService chestService;
    private final ChestTransferService transferService;
    private final RCharacterService characterService;
    private final RUserService userService;

    private record Party(PlayerId playerId, RCharacter character, RUser user, WChest chest, ExchangeOffer offer) {}

    /**
     * Take everything from both players first, and hand it out only if all of it was there. Otherwise both keep what
     * they have.
     *
     * @return why the exchange is not possible, empty if it is done
     */
    public Optional<String> execute(
            WorldId worldId, PlayerId playerA, ExchangeOffer offerA, PlayerId playerB, ExchangeOffer offerB) {
        if (!offerA.accepts(offerB) || !offerB.accepts(offerA)) return Optional.of("The offer has changed");
        Party a = party(worldId, playerA, offerA).orElse(null);
        Party b = party(worldId, playerB, offerB).orElse(null);
        if (a == null || b == null) return Optional.of("Character not found");

        UndoStack undo = new UndoStack();
        List<ItemRef> forA = new ArrayList<>();
        List<ItemRef> forB = new ArrayList<>();
        Optional<String> problem = takeCurrency(a, undo)
                .or(() -> takeCurrency(b, undo))
                .or(() -> takeItems(b, offerA, forA, undo))
                .or(() -> takeItems(a, offerB, forB, undo));
        if (problem.isPresent()) {
            undo.rollback();
            log.info("Exchange between {} and {} not possible: {}", playerA.getId(), playerB.getId(), problem.get());
            return problem;
        }

        hand(worldId, a, forA, offerB);
        hand(worldId, b, forB, offerA);
        log.info(
                "Exchanged: {} gets {} items, {} silver, {} gold; {} gets {} items, {} silver, {} gold",
                playerA.getId(),
                forA.size(),
                offerB.silver(),
                offerB.gold(),
                playerB.getId(),
                forB.size(),
                offerA.silver(),
                offerA.gold());
        return Optional.empty();
    }

    private Optional<Party> party(WorldId worldId, PlayerId playerId, ExchangeOffer offer) {
        RCharacter character = characterService
                .findByRegionAndName(worldId.getRegionId(), playerId.getCharacterId())
                .orElse(null);
        RUser user = userService.getByUsername(playerId.getUserId()).orElse(null);
        if (character == null || user == null) return Optional.empty();
        WChest chest = chestService.getOrCreateUserTransferChest(worldId.getId(), playerId);
        return Optional.of(new Party(playerId, character, user, chest, offer));
    }

    private Optional<String> takeCurrency(Party party, UndoStack undo) {
        String name = party.playerId().getCharacterId();
        String characterId = party.character().getId();
        String userId = party.user().getId();
        int silver = party.offer().silver();
        int gold = party.offer().gold();
        return take(
                        name + " has not enough silver",
                        () -> characterService.changeSilver(characterId, -silver),
                        () -> characterService.changeSilver(characterId, silver),
                        undo)
                .or(() -> take(
                        name + " has not enough gold",
                        () -> userService.changeGold(userId, -gold),
                        () -> userService.changeGold(userId, gold),
                        undo));
    }

    private static Optional<String> take(String problem, BooleanSupplier step, Runnable undoStep, UndoStack undo) {
        if (!step.getAsBoolean()) return Optional.of(problem);
        undo.add(undoStep);
        return Optional.empty();
    }

    private Optional<String> takeItems(Party from, ExchangeOffer wanted, List<ItemRef> taken, UndoStack undo) {
        for (var item : wanted.items().entrySet()) {
            Optional<ItemRef> ref = transferService.take(from.chest().getId(), item.getKey(), item.getValue(), undo);
            if (ref.isEmpty()) {
                return Optional.of("Not enough " + item.getKey() + " in the chest of "
                        + from.playerId().getCharacterId());
            }
            taken.add(ref.get());
        }
        return Optional.empty();
    }

    private void hand(WorldId worldId, Party to, List<ItemRef> items, ExchangeOffer given) {
        items.forEach(item -> transferService.deliver(
                item, to.character().getId(), worldId, to.chest().getId()));
        characterService.changeSilver(to.character().getId(), given.silver());
        userService.changeGold(to.user().getId(), given.gold());
    }
}
