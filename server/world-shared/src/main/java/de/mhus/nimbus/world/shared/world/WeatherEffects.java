package de.mhus.nimbus.world.shared.world;

import java.util.Map;

/**
 * Effects of the weather in a world.
 *
 * @param enabled   false if the weather is only to look at
 * @param scenarios name of the scenario to its effect
 */
public record WeatherEffects(Boolean enabled, Map<String, WeatherEffect> scenarios) {

    public WeatherEffects {
        enabled = !Boolean.FALSE.equals(enabled);
        scenarios = scenarios == null ? Map.of() : scenarios;
    }

    public WeatherEffect of(String scenario) {
        return enabled ? scenarios.getOrDefault(scenario, WeatherEffect.NONE) : WeatherEffect.NONE;
    }
}
