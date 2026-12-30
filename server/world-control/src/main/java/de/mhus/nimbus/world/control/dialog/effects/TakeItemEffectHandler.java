package de.mhus.nimbus.world.control.dialog.effects;

import de.mhus.nimbus.world.control.dialog.DialogContext;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Effect;
import de.mhus.nimbus.world.control.dialog.DialogEffectHandler;
import de.mhus.nimbus.world.control.dialog.DialogEffectRefusedException;
import de.mhus.nimbus.world.shared.region.RCharacterService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

@Component
@RequiredArgsConstructor
@Slf4j
public class TakeItemEffectHandler implements DialogEffectHandler {

    private final RCharacterService characterService;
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
        if (!characterService.removeBackpackItem(characterId, effect.item(), count)) {
            throw new DialogEffectRefusedException(
                    "character " + characterId + " does not have " + count + " " + effect.item());
        }
        itemNotifier.notifyChange(ctx, effect.item(), -count);
        log.debug("Took {} x{} from character {}", effect.item(), count, characterId);
    }
}
