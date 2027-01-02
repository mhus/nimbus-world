package de.mhus.nimbus.world.player.service;

import de.mhus.nimbus.world.player.session.PlayerSession;
import de.mhus.nimbus.world.shared.world.RunningWeatherService;
import de.mhus.nimbus.world.shared.world.WeatherEffect;
import de.mhus.nimbus.world.shared.world.WeatherEffectService;
import java.util.List;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * The weather around a player. The client shows it and slows the player down, thirst and stamina are calculated here
 * with the effect at the session.
 */
@Service
@RequiredArgsConstructor
public class PlayerWeatherService {

    /** Client command for the factor of the walking speed, 1 is normal. */
    private static final String SPEED_COMMAND = "weatherSpeed";

    private final WeatherEffectService effectService;
    private final ClientService clientService;

    /** @param args the scenario and its parameters */
    public void startWeather(PlayerSession session, List<String> args) {
        clientService.sendCommand(session, RunningWeatherService.COMMAND, args);
        session.setWeather(args.isEmpty() ? null : args.getFirst());

        WeatherEffect previous = session.getWeatherEffect();
        WeatherEffect effect = args.isEmpty() || session.getWorldId() == null
                ? WeatherEffect.NONE
                : effectService.find(session.getWorldId()).of(args.getFirst());
        session.setWeatherEffect(effect);
        if (!effect.speed().equals(previous.speed())) {
            clientService.sendCommand(session, SPEED_COMMAND, List.of(String.valueOf(effect.speed())));
        }
    }
}
