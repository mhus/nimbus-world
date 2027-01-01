package de.mhus.nimbus.world.control.dialog.effects;

import de.mhus.nimbus.world.control.dialog.DialogConditionEvaluator;
import de.mhus.nimbus.world.control.dialog.DialogContext;
import de.mhus.nimbus.world.control.dialog.DialogDtos.Effect;
import de.mhus.nimbus.world.control.dialog.DialogEffectHandler;
import de.mhus.nimbus.world.control.dialog.DialogEffectRefusedException;
import de.mhus.nimbus.world.shared.client.WorldClientService;
import de.mhus.nimbus.world.shared.world.LogicStateExpression;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Changes a state of the Logic Machine, its rules follow.
 *
 * Usage in playbook: {"type": "setLogic", "flag": "millerkey.stage", "from": "found", "value": "done"}
 * Without a package the flag belongs to 'dialog', the default value is true. With 'from' the effect is refused if the
 * state has another value, so what follows happens only once.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class SetLogicEffectHandler implements DialogEffectHandler {

    private final WorldClientService worldClientService;

    @Override
    public String getEffectType() {
        return "setLogic";
    }

    @Override
    public void execute(Effect effect, DialogContext ctx) {
        String key = LogicStateExpression.qualifyKey(effect.flag(), DialogConditionEvaluator.LOGIC_PACKAGE);
        Object value = effect.value() != null ? effect.value() : true;
        String assignment = effect.from() == null
                ? LogicStateExpression.assignment(key, value)
                : LogicStateExpression.assignment(key, effect.from(), value);

        Set<String> changed;
        try {
            changed = worldClientService.applyLogic(
                    ctx.getWorldId(), List.of(assignment), "dialog:" + ctx.getPlaybookName());
        } catch (Exception e) {
            log.error("Could not set logic flag {} in world {}", key, ctx.getWorldId(), e);
            throw new DialogEffectRefusedException("Logic Machine did not answer: " + e.getMessage(), e);
        }
        if (effect.from() != null && changed.isEmpty()) {
            throw new DialogEffectRefusedException(key + " is not " + effect.from());
        }
        log.debug("Set logic flag {} = {} in world {}", key, value, ctx.getWorldId());
    }
}
