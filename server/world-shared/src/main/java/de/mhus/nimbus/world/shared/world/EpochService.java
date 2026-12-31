package de.mhus.nimbus.world.shared.world;

import de.mhus.nimbus.shared.types.WorldId;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Epochs of a world: the steps of its story. The world defines them, every instance is in one of them and goes on when
 * its story does.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class EpochService {

    /** Job that takes the content of an epoch over into a new one, for a main world with all its zones */
    public static final String CREATE_JOB = "epoch-create";

    private final WWorldService worldService;
    private final WWorldInstanceService instanceService;

    /** Epochs of the world in their order. */
    public List<WEpochMeta> list(String worldId) {
        return Optional.ofNullable(requireWorld(worldId).getEpoches()).orElse(List.of()).stream()
                .sorted(Comparator.comparingInt(WEpochMeta::getEpoch))
                .toList();
    }

    public Optional<WEpochMeta> find(String worldId, int epoch) {
        return list(worldId).stream().filter(meta -> meta.getEpoch() == epoch).findFirst();
    }

    /** @throws IllegalArgumentException if the world has no such epoch */
    public WEpochMeta require(String worldId, int epoch) {
        return find(worldId, epoch)
                .orElseThrow(() -> new IllegalArgumentException("Epoch " + epoch + " does not exist in " + worldId
                        + ", it has "
                        + list(worldId).stream().map(WEpochMeta::getEpoch).toList()));
    }

    /**
     * Define the next epoch. Its content is not there yet, the job "epoch-create" takes it over from the parent.
     *
     * @param parent epoch it goes on from, null for the last one
     */
    public WEpochMeta define(
            String worldId, String name, String title, String description, String worldStatus, Integer parent) {
        List<WEpochMeta> epochs = list(worldId);
        if (epochs.isEmpty()) {
            throw new IllegalArgumentException(worldId + " has no epoch to go on from");
        }
        if (StringUtils.isBlank(name)) {
            throw new IllegalArgumentException("An epoch needs a name");
        }
        if (epochs.stream().anyMatch(meta -> name.equals(meta.getName()))) {
            throw new IllegalArgumentException("Epoch " + name + " exists already in " + worldId);
        }
        WEpochMeta source = parent == null ? epochs.getLast() : require(worldId, parent);
        WEpochMeta created = WEpochMeta.builder()
                .epoch(epochs.getLast().getEpoch() + 1)
                .parentEpoch(source.getEpoch())
                .name(name)
                .title(StringUtils.trimToNull(title))
                .description(description)
                .worldStatus(StringUtils.defaultIfBlank(worldStatus, source.getWorldStatus()))
                .build();
        List<WEpochMeta> all = new ArrayList<>(epochs);
        all.add(created);
        store(worldId, all);
        log.info("Defined epoch {} ({}) of {} from {}", created.getEpoch(), name, worldId, source.getEpoch());
        return created;
    }

    /** Change what is shown of an epoch, null keeps a value. */
    public WEpochMeta describe(String worldId, int epoch, String title, String description, String worldStatus) {
        List<WEpochMeta> epochs = list(worldId);
        WEpochMeta changed = epochs.stream()
                .filter(meta -> meta.getEpoch() == epoch)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("Epoch " + epoch + " does not exist in " + worldId));
        changed.setTitle(title == null ? changed.getTitle() : StringUtils.trimToNull(title));
        changed.setDescription(Objects.requireNonNullElse(description, changed.getDescription()));
        changed.setWorldStatus(StringUtils.defaultIfBlank(worldStatus, changed.getWorldStatus()));
        store(worldId, epochs);
        return changed;
    }

    /**
     * Take an instance on to a later epoch. The story never goes back: an instance that is there already, or further,
     * stays as it is.
     *
     * @return whether the epoch of the instance has changed
     */
    public boolean raise(String instanceId, int epoch) {
        WWorldInstance instance = requireInstance(instanceId);
        if (instance.getEpoch() >= epoch) {
            log.debug("Instance {} is in epoch {} already, not raised to {}", instanceId, instance.getEpoch(), epoch);
            return false;
        }
        return switchTo(instanceId, epoch);
    }

    /** Take an instance to any epoch, also back. This is for tests, a story uses {@link #raise}. */
    public boolean switchTo(String instanceId, int epoch) {
        WWorldInstance instance = requireInstance(instanceId);
        require(instance.getWorldId(), epoch);
        return instanceService.switchInstanceEpoch(instance.getInstanceId(), epoch);
    }

    private WWorldInstance requireInstance(String instanceId) {
        WorldId worldId = WorldId.of(instanceId)
                .filter(WorldId::isInstance)
                .orElseThrow(() -> new IllegalArgumentException("Not an instance: " + instanceId));
        if (worldId.isEditorInstance()) {
            throw new IllegalArgumentException("The epoch of an editor instance is fixed: " + instanceId);
        }
        return instanceService
                .findByInstanceIdWithValidation(worldId.getId())
                .orElseThrow(() -> new IllegalArgumentException("Instance not found: " + instanceId));
    }

    private void store(String worldId, List<WEpochMeta> epochs) {
        worldService.updateWorld(mainWorld(worldId), world -> world.setEpoches(new ArrayList<>(epochs)));
    }

    private WWorld requireWorld(String worldId) {
        return worldService
                .getByWorldId(mainWorld(worldId))
                .orElseThrow(() -> new IllegalArgumentException("World not found: " + worldId));
    }

    /** Epochs belong to the main world, its zones go on together with it. */
    private static WorldId mainWorld(String worldId) {
        return WorldId.of(worldId)
                .orElseThrow(() -> new IllegalArgumentException("Invalid worldId: " + worldId))
                .toMainWorld();
    }
}
