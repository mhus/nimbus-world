package de.mhus.nimbus.world.control.dialog.effects;

import de.mhus.nimbus.world.control.dialog.DialogContext;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Effect;
import de.mhus.nimbus.world.control.dialog.DialogEffectHandler;
import de.mhus.nimbus.world.control.dialog.DialogEffectRefusedException;
import de.mhus.nimbus.world.shared.region.InventoryService;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class TakeItemEffectHandler implements DialogEffectHandler {

    private final InventoryService inventoryService;
    private final ItemNotifier itemNotifier;

    @Override
    public String getEffectType() {
        return "takeItem";
    }

    @Override
    public void execute(Effect effect, DialogContext ctx) {
        if (ctx.getCharacter() == null) {
            throw new DialogEffectRefusedException("no character in context");
        }
        int count = effect.count() != null ? effect.count() : 1;
        String characterId = ctx.getCharacter().getId();
        Map<String, Integer> taken = inventoryService.takeByTemplate(characterId, effect.item(), count);
        if (taken.isEmpty()) {
            throw new DialogEffectRefusedException(
                    "character " + characterId + " does not have " + count + " " + effect.item());
        }
        inventoryService.discard(ctx.getCharacter().getRegionId(), taken);
        itemNotifier.notifyChange(ctx, effect.item(), -count);
        log.debug("Took {} x{} from character {}", effect.item(), count, characterId);
    }
}
