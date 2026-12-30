package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.Vector3;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Triggers of a world: what happens in it changes states of the Logic Machine, without a block or an item that does it.
 * A trigger waits for players that enter a place or for entities they defeat. It belongs to the base world, the states
 * to the instance.
 */
@Service
@RequiredArgsConstructor
public class LogicTriggerService {

    private static final String COLLECTION = "logic-triggers";
    private static final long CACHE_TTL_MS = 10_000;
    /** Nobody walks that far between two checks, it was a teleport. */
    private static final double MAX_WAY = 40;

    private final WAnythingService anythingService;
    private final LogicEditService logicEditService;

    private final Map<String, CachedTriggers> cache = new ConcurrentHashMap<>();

    private record CachedTriggers(List<Trigger> triggers, long expiresAt) {}

    /**
     * Either place or defeat is set.
     *
     * @param condition expression over states, the trigger does nothing if it is false
     * @param logic     assignments of states
     * @param epoches   null for all
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Trigger(
            String name,
            String description,
            Place place,
            Defeat defeat,
            String condition,
            List<String> logic,
            List<Integer> epoches) {

        boolean isIn(int epoch) {
            return epoches == null || epoches.isEmpty() || epoches.contains(epoch);
        }
    }

    /**
     * A round place.
     *
     * @param y null for all heights, otherwise the radius is the limit above and below too
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Place(double x, Double y, double z, double radius) {

        public boolean contains(double atX, double atY, double atZ) {
            return Math.hypot(atX - x, atZ - z) <= radius && (y == null || Math.abs(atY - y) <= radius);
        }

        /**
         * True for a way that begins outside and leads into the place or through it. After a teleport only the end
         * of the way counts.
         */
        public boolean isEntered(Vector3 from, Vector3 to) {
            if (contains(from.getX(), from.getY(), from.getZ())) {
                return false;
            }
            if (Math.hypot(to.getX() - from.getX(), to.getZ() - from.getZ()) > MAX_WAY) {
                return contains(to.getX(), to.getY(), to.getZ());
            }
            double dx = to.getX() - from.getX();
            double dy = to.getY() - from.getY();
            double dz = to.getZ() - from.getZ();
            int steps = Math.max(1, (int) Math.ceil(Math.sqrt(dx * dx + dy * dy + dz * dz)));
            for (int step = 1; step <= steps; step++) {
                double part = (double) step / steps;
                if (contains(from.getX() + dx * part, from.getY() + dy * part, from.getZ() + dz * part)) {
                    return true;
                }
            }
            return false;
        }
    }

    /**
     * One of them has to be set.
     *
     * @param entity name of an entity or a group of animals
     * @param model  entity model, for all entities of that kind
     */
    @JsonIgnoreProperties(ignoreUnknown = true)
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Defeat(String entity, String model) {

        public boolean matches(WEntity defeated) {
            return (StringUtils.isBlank(model) || model.equals(defeated.getModelId()))
                    && (StringUtils.isBlank(entity)
                            || entity.equals(defeated.getName())
                            || defeated.getName().startsWith(entity + "_"));
        }
    }

    /**
     * Create or replace a trigger.
     *
     * @throws IllegalArgumentException if it could never work
     */
    public Trigger save(String worldId, Trigger trigger) {
        String baseWorldId = baseWorldId(worldId);
        validate(trigger);
        Set<String> defined = logicEditService.listStates(baseWorldId, null).stream()
                .map(LogicEditService.State::name)
                .collect(Collectors.toSet());
        for (String expression : trigger.logic()) {
            requireStates(expression, defined);
        }
        if (StringUtils.isNotBlank(trigger.condition())) {
            requireStates(trigger.condition(), defined);
        }
        anythingService.put(
                baseWorldId, COLLECTION, trigger.name(), trigger.name(), trigger.description(), "trigger", trigger);
        cache.remove(baseWorldId);
        return trigger;
    }

    public void delete(String worldId, String name) {
        String baseWorldId = baseWorldId(worldId);
        if (!anythingService.exists(baseWorldId, COLLECTION, name)) {
            throw new IllegalArgumentException("Trigger not found: " + name);
        }
        anythingService.deleteByWorldIdAndCollectionAndName(baseWorldId, COLLECTION, name);
        cache.remove(baseWorldId);
    }

    public List<Trigger> list(String worldId) {
        return anythingService.findByWorldIdAndCollectionAndEnabled(baseWorldId(worldId), COLLECTION, true).stream()
                .map(entity -> entity.getDataAs(Trigger.class).orElse(null))
                .filter(Objects::nonNull)
                .toList();
    }

    /** Triggers of the places a player has entered on the way, changes of them work after some seconds. */
    public List<Trigger> findEntered(String worldId, int epoch, Vector3 from, Vector3 to) {
        return cached(worldId).stream()
                .filter(trigger -> trigger.place() != null && trigger.isIn(epoch))
                .filter(trigger -> trigger.place().isEntered(from, to))
                .toList();
    }

    /** Triggers for a defeated entity, changes of them work after some seconds. */
    public List<Trigger> findDefeated(String worldId, int epoch, WEntity defeated) {
        return cached(worldId).stream()
                .filter(trigger -> trigger.defeat() != null && trigger.isIn(epoch))
                .filter(trigger -> trigger.defeat().matches(defeated))
                .toList();
    }

    private List<Trigger> cached(String worldId) {
        String baseWorldId = baseWorldId(worldId);
        long now = System.currentTimeMillis();
        CachedTriggers cached = cache.get(baseWorldId);
        if (cached == null || cached.expiresAt() <= now) {
            cached = new CachedTriggers(list(baseWorldId), now + CACHE_TTL_MS);
            cache.put(baseWorldId, cached);
        }
        return cached.triggers();
    }

    private static void validate(Trigger trigger) {
        if (StringUtils.isBlank(trigger.name())) {
            throw new IllegalArgumentException("A trigger needs a name");
        }
        if ((trigger.place() == null) == (trigger.defeat() == null)) {
            throw new IllegalArgumentException("A trigger needs either a place or a defeat");
        }
        if (trigger.place() != null && trigger.place().radius() <= 0) {
            throw new IllegalArgumentException("A place needs a radius");
        }
        if (trigger.defeat() != null
                && StringUtils.isAllBlank(
                        trigger.defeat().entity(), trigger.defeat().model())) {
            throw new IllegalArgumentException("Name the entity or the model that has to be defeated");
        }
        if (trigger.logic() == null || trigger.logic().isEmpty()) {
            throw new IllegalArgumentException("A trigger has to change a state, e.g. state.hunt.count = 1");
        }
    }

    private static void requireStates(String expression, Set<String> defined) {
        LogicStateExpression.requireValid(expression);
        Set<String> states = LogicStateExpression.keysOf(expression, null);
        if (states.isEmpty()) {
            throw new IllegalArgumentException("Name the states as state.package.name: " + expression);
        }
        // Without a default value a counter could not count
        for (String state : states) {
            if (!defined.contains(state)) {
                throw new IllegalArgumentException(
                        "State " + state + " has no default value, define it with logic_state_define or quest_save");
            }
        }
    }

    private static String baseWorldId(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toBaseWorldId()
                .getId();
    }
}
