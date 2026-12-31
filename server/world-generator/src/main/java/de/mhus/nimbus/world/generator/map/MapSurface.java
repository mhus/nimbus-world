package de.mhus.nimbus.world.generator.map;

import java.util.List;
import java.util.Locale;
import lombok.Getter;
import lombok.RequiredArgsConstructor;

/** Kinds of ground a map distinguishes, with their color. */
@Getter
@RequiredArgsConstructor
enum MapSurface {
    GRASS(0xB9CC8E),
    DIRT(0xCDB48C),
    SAND(0xEBDDAE),
    SNOW(0xF1F2EE),
    ROCK(0xBDB8AC),
    LAVA(0xD9764A),
    WATER(0x9CC3D5),
    PATH(0xF6E7C1);

    /** Words of the block type in the order they count: a grass path is a path. */
    private static final List<Words> WORDS = List.of(
            new Words(PATH, List.of("path", "street", "trail", "str1", "str2")),
            new Words(SNOW, List.of("snow", "ice")),
            new Words(SAND, List.of("sand")),
            new Words(LAVA, List.of("lava", "magma")),
            new Words(GRASS, List.of("grass", "moss", "mycelium")),
            new Words(DIRT, List.of("dirt", "podzol", "mud", "clay", "farmland", "soul_soil")));

    private final int color;

    private record Words(MapSurface surface, List<String> words) {}

    /** The basic blocks of the shared collection have short names. */
    static MapSurface ofBlock(String blockTypeId) {
        String type = blockTypeId.toLowerCase(Locale.ROOT);
        return switch (type) {
            case "n:g" -> GRASS;
            case "n:d" -> DIRT;
            case "n:sa", "n:ds" -> SAND;
            case "n:sn" -> SNOW;
            case "n:w", "n:o" -> WATER;
            default ->
                WORDS.stream()
                        .filter(entry -> entry.words().stream().anyMatch(type::contains))
                        .map(Words::surface)
                        .findFirst()
                        .orElse(ROCK);
        };
    }
}
