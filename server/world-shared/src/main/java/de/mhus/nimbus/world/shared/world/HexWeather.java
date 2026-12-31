package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonCreator;
import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonValue;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Stream;
import org.apache.commons.lang3.StringUtils;

/**
 * Weather of a hex, stored as JSON in its parameters.
 *
 * @param base             scenario the weather starts with and falls back to
 * @param baseWeight       additional weight of the base scenario
 * @param scenarios        what can happen, by the name of the scenario
 * @param seasonModifier   season to scenario to a value that is added to its weight
 * @param daytimeModifier  time of day to scenario to a value that is added to its weight
 * @param permanent        true if the base scenario never changes
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record HexWeather(
        String base,
        Double baseWeight,
        Map<String, Scenario> scenarios,
        Map<String, Map<String, Double>> seasonModifier,
        Map<String, Map<String, Double>> daytimeModifier,
        Boolean permanent) {

    public static final int MIN_DURATION = 30;
    public static final int MAX_DURATION = 1800;

    private static final double DEFAULT_BASE_WEIGHT = 0.3;
    public static final List<Integer> DEFAULT_MIX_DURATION = List.of(120, 600);

    public HexWeather {
        if (StringUtils.isBlank(base)) {
            throw new IllegalArgumentException("The weather needs a base scenario");
        }
        baseWeight = Objects.requireNonNullElse(baseWeight, DEFAULT_BASE_WEIGHT);
        scenarios = scenarios == null ? Map.of() : scenarios;
        seasonModifier = seasonModifier == null ? Map.of() : seasonModifier;
        daytimeModifier = daytimeModifier == null ? Map.of() : daytimeModifier;
        permanent = Boolean.TRUE.equals(permanent);
    }

    /**
     * @param weight   chance compared to the other scenarios
     * @param duration minimum and maximum in seconds
     * @param next     scenarios that can follow, the base scenario always can
     * @param params   values for the script of the scenario, e.g. intensity
     */
    @JsonInclude(JsonInclude.Include.NON_EMPTY)
    public record Scenario(Double weight, List<Integer> duration, List<String> next, Map<String, Range> params) {

        private static final double DEFAULT_WEIGHT = 0.5;
        private static final List<Integer> DEFAULT_DURATION = List.of(MIN_DURATION, 300);

        public Scenario {
            weight = Objects.requireNonNullElse(weight, DEFAULT_WEIGHT);
            duration = duration == null || duration.isEmpty() ? DEFAULT_DURATION : duration;
            next = next == null ? List.of() : next;
            params = params == null ? Map.of() : params;
            if (weight < 0) {
                throw new IllegalArgumentException("The weight of a scenario must not be negative");
            }
            if (duration.size() != 2 || duration.get(0) > duration.get(1)) {
                throw new IllegalArgumentException("The duration needs a minimum and a maximum: " + duration);
            }
        }

        public int minDuration() {
            return Math.clamp(duration.get(0), MIN_DURATION, MAX_DURATION);
        }

        public int maxDuration() {
            return Math.clamp(duration.get(1), MIN_DURATION, MAX_DURATION);
        }
    }

    /** Range of a random value, in JSON [min, max] or a single number for a fixed value. */
    public record Range(double min, double max) {

        public Range {
            if (min > max) {
                throw new IllegalArgumentException("The minimum is greater than the maximum: " + min + ", " + max);
            }
        }

        @JsonCreator(mode = JsonCreator.Mode.DELEGATING)
        public static Range of(Object value) {
            return switch (value) {
                case Number number -> new Range(number.doubleValue(), number.doubleValue());
                case List<?> list
                when list.size() == 2 && list.get(0) instanceof Number min && list.get(1) instanceof Number max ->
                    new Range(min.doubleValue(), max.doubleValue());
                case null, default ->
                    throw new IllegalArgumentException("Expected a number or [minimum, maximum]: " + value);
            };
        }

        @JsonValue
        public Object toJson() {
            return min == max ? number(min) : List.of(number(min), number(max));
        }

        /** Whether the random value is a whole number, like an intensity from 20 to 70. */
        public boolean whole() {
            return min >= 1 && isWhole(min) && isWhole(max);
        }

        private static Number number(double value) {
            if (isWhole(value)) {
                return (long) value;
            }
            return value;
        }

        private static boolean isWhole(double value) {
            return value == Math.rint(value);
        }
    }

    /**
     * Weather that changes at random between scenarios, each may follow each. In the long run a scenario takes its
     * share of the time, so one that lasts longer is chosen less often.
     *
     * @param shares  scenario to its share, e.g. 90 and 10, the sum does not matter
     * @param details durations and parameters of the scenarios, weight and next ones are ignored
     */
    public static HexWeather ofMix(Map<String, Double> shares, Map<String, Scenario> details) {
        if (shares.isEmpty() || shares.values().stream().anyMatch(share -> share == null || share <= 0)) {
            throw new IllegalArgumentException("The mix needs scenarios with a share greater than 0: " + shares);
        }
        double total = shares.values().stream().mapToDouble(Double::doubleValue).sum();
        double defaultMean = (DEFAULT_MIX_DURATION.get(0) + DEFAULT_MIX_DURATION.get(1)) / 2.0;
        List<String> names = List.copyOf(shares.keySet());

        Map<String, Scenario> scenarios = new LinkedHashMap<>();
        shares.forEach((name, share) -> {
            Scenario detail = details.get(name);
            List<Integer> duration = detail == null ? DEFAULT_MIX_DURATION : detail.duration();
            Scenario scenario = new Scenario(null, duration, names, detail == null ? null : detail.params());
            double mean = (scenario.minDuration() + scenario.maxDuration()) / 2.0;
            scenarios.put(name, new Scenario(share / total * defaultMean / mean, duration, names, scenario.params()));
        });
        String base = shares.entrySet().stream()
                .max(Map.Entry.comparingByValue())
                .orElseThrow()
                .getKey();
        return new HexWeather(base, 0.0, scenarios, null, null, null);
    }

    /** Every scenario that is named somewhere. */
    public List<String> scenarioNames() {
        return Stream.of(
                        Stream.of(base),
                        scenarios.keySet().stream(),
                        scenarios.values().stream().flatMap(scenario -> scenario.next().stream()),
                        seasonModifier.values().stream().flatMap(modifier -> modifier.keySet().stream()),
                        daytimeModifier.values().stream().flatMap(modifier -> modifier.keySet().stream()))
                .flatMap(names -> names)
                .distinct()
                .toList();
    }
}
