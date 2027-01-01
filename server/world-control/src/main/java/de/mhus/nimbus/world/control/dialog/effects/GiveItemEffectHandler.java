package de.mhus.nimbus.world.control.dialog.effects;

import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.control.dialog.DialogContext;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Effect;
import de.mhus.nimbus.world.control.dialog.DialogEffectHandler;
import de.mhus.nimbus.world.shared.region.InventoryService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class GiveItemEffectHandler implements DialogEffectHandler {

    private final InventoryService inventoryService;
    private final ItemNotifier itemNotifier;

    @Override
    public String getEffectType() {
        return "giveItem";
    }

    @Override
    public void execute(Effect effect, DialogContext ctx) {
        if (ctx.getCharacter() == null) {
            log.warn("Cannot give item: no character in context");
            return;
        }
        int count = effect.count() != null ? effect.count() : 1;
        boolean success = inventoryService.give(
                ctx.getCharacter().getId(), WorldId.unchecked(ctx.getWorldId()), effect.item(), count);
        if (success) {
            itemNotifier.notifyChange(ctx, effect.item(), count);
            log.debug(
                    "Gave {} x{} to character {}",
                    effect.item(),
                    count,
                    ctx.getCharacter().getId());
        } else {
            log.warn(
                    "Failed to give item {} to character {}",
                    effect.item(),
                    ctx.getCharacter().getId());
        }
    }
}
