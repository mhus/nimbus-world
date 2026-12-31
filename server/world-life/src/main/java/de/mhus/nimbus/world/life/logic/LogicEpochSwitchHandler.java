package de.mhus.nimbus.world.life.logic;

import de.mhus.nimbus.world.shared.world.EpochService;
import de.mhus.nimbus.world.shared.world.LogicEditService;
import java.util.Map;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

/**
 * Effect handler that takes the instance on to the next part of its story.
 *
 * Parameters:
 * - epoch: number of the epoch (required). An instance that is there already, or further, stays as it is.
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class LogicEpochSwitchHandler implements LogicEffectHandler {

    private final EpochService epochService;

    @Override
    public Set<String> execute(Map<String, String> parameters, LogicContext context) {
        int epoch = Integer.parseInt(parameters.get("epoch").trim());
        if (epochService.raise(context.getWorldId(), epoch)) {
            log.info("Story of {} goes on in epoch {}: {}", context.getWorldId(), epoch, context.getSource());
        }
        return Set.of();
    }

    @Override
    public String getType() {
        return LogicEditService.EPOCH_SWITCH;
    }
}
