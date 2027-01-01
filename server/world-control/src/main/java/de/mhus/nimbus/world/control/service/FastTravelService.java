package de.mhus.nimbus.world.control.service;

import de.mhus.nimbus.generated.types.Area;
import de.mhus.nimbus.generated.types.HexVector2;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.world.shared.dto.TravelPlace;
import de.mhus.nimbus.world.shared.session.SessionCommandService;
import de.mhus.nimbus.world.shared.world.HexSettingsService;
import de.mhus.nimbus.world.shared.world.WHexGrid;
import de.mhus.nimbus.world.shared.world.WHexGridService;
import de.mhus.nimbus.world.shared.world.WProgressService;
import de.mhus.nimbus.world.shared.world.WWorldService;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.ThreadLocalRandom;
import java.util.stream.Stream;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;

/**
 * Travel from the map: to the start of the world and to the entry points of the hexes the player has been to. The player
 * stays in the instance and in the session.
 */
@Service
@RequiredArgsConstructor
public class FastTravelService {

    /** The start of a world has no hex, the ids of the others are their position like "1;0". */
    static final String START = "start";

    private static final String EXPLORED_HEX = "EXPLORED_HEX";

    private final WWorldService worldService;
    private final WHexGridService hexGridService;
    private final HexSettingsService hexSettingsService;
    private final WProgressService progressService;
    private final SessionCommandService sessionCommandService;

    private record Destination(TravelPlace place, Area area) {}

    /** The start of the world first, then the hexes by title. */
    public List<TravelPlace> places(String worldId, String playerId, int epoch) {
        return destinations(worldId, playerId, epoch).map(Destination::place).toList();
    }

    /** @return false if the player cannot travel there */
    public boolean travel(String worldId, String playerId, int epoch, String placeId) {
        Optional<Area> area = destinations(worldId, playerId, epoch)
                .filter(destination -> destination.place().id().equals(placeId))
                .findFirst()
                .map(Destination::area);
        area.map(FastTravelService::arrival)
                .ifPresent(args -> sessionCommandService.sendToPlayerInWorld(
                        worldId, playerId, SessionCommandService.CMD_FAST_TRAVEL, args));
        return area.isPresent();
    }

    private Stream<Destination> destinations(String worldId, String playerId, int epoch) {
        return Stream.concat(start(worldId).stream(), exploredHexes(worldId, playerId, epoch));
    }

    private Optional<Destination> start(String worldId) {
        return worldService
                .getByWorldId(worldId)
                .map(world -> world.getPublicData())
                .map(info -> info.getEntryPoint())
                .map(entryPoint -> entryPoint.getArea())
                .filter(area -> area.getPosition() != null)
                .map(area -> destination(START, null, area));
    }

    private Stream<Destination> exploredHexes(String worldId, String playerId, int epoch) {
        List<HexVector2> explored =
                progressService.findByWorldIdAndPlayerIdAndType(worldId, playerId, EXPLORED_HEX).stream()
                        .map(progress -> parsePosition(progress.getQuest()))
                        .toList();
        return hexGridService.findByWorldIdAndPositions(worldId, explored, epoch).values().stream()
                .filter(FastTravelService::hasEntryPoint)
                .map(hex -> destination(
                        hex.getPosition(),
                        hexSettingsService.findTitle(hex).orElseGet(hex::getPosition),
                        hex.getPublicData().getEntryPoint()))
                .sorted(Comparator.comparing(destination -> destination.place().title()));
    }

    private static HexVector2 parsePosition(String key) {
        String[] parts = key.split(";");
        return HexVector2.builder()
                .q(Integer.parseInt(parts[0]))
                .r(Integer.parseInt(parts[1]))
                .build();
    }

    private static boolean hasEntryPoint(WHexGrid hex) {
        return hex.getPublicData() != null
                && hex.getPublicData().getEntryPoint() != null
                && hex.getPublicData().getEntryPoint().getPosition() != null;
    }

    private static Destination destination(String id, String title, Area area) {
        Vector3Int size = sizeOf(area);
        return new Destination(
                new TravelPlace(
                        id,
                        title,
                        area.getPosition().getX() + size.getX() / 2,
                        area.getPosition().getZ() + size.getZ() / 2),
                area);
    }

    /** Somewhere in the area like after a login, so players do not stand in each other. */
    private static List<String> arrival(Area area) {
        Vector3Int position = area.getPosition();
        Vector3Int size = sizeOf(area);
        return Stream.of(
                        within(position.getX(), size.getX()),
                        within(position.getY(), size.getY()),
                        within(position.getZ(), size.getZ()))
                .map(String::valueOf)
                .toList();
    }

    private static int within(int start, int size) {
        return start + ThreadLocalRandom.current().nextInt(Math.max(1, size));
    }

    private static Vector3Int sizeOf(Area area) {
        return area.getSize() != null
                ? area.getSize()
                : Vector3Int.builder().x(0).y(0).z(0).build();
    }
}
