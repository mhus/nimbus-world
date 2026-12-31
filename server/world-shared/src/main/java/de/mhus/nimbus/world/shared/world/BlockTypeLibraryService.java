package de.mhus.nimbus.world.shared.world;

import com.fasterxml.jackson.annotation.JsonInclude;
import de.mhus.nimbus.generated.types.BlockEffect;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.BlockTypeType;
import de.mhus.nimbus.generated.types.IlluminationModifier;
import de.mhus.nimbus.generated.types.PhysicsModifier;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.TextureKey;
import de.mhus.nimbus.generated.types.TransparencyMode;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.generated.types.WindModifier;
import de.mhus.nimbus.shared.types.WorldId;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.stream.Stream;
import lombok.Builder;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.ObjectUtils;
import org.apache.commons.lang3.StringUtils;
import org.springframework.stereotype.Service;

/**
 * Reads and changes the look and the behavior of the block types of a collection, in
 * their default status.
 */
@Service
@RequiredArgsConstructor
public class BlockTypeLibraryService {

    /** Used by the client for missing values. */
    private static final double DEFAULT_WIND = 0.5;

    private final WBlockTypeService blockTypeService;
    private final SAssetService assetService;

    /**
     * @param path      asset path with the prefix of its collection, without one it is
     *                  looked up in the collection of the block type
     * @param twoSided  visible from behind as well, for flat shapes
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Texture(String path, TransparencyMode transparency, Boolean twoSided, Double opacity, String color) {}

    /**
     * Values of a block type, null for those to keep.
     *
     * @param textures      replaces all textures
     * @param box           part of the position it fills, null also if it is no box
     * @param openBox       the same for the status open of a door or window, which is not solid then
     * @param autoClimbable walk up without jumping
     * @param light         strength of the light it emits, 0 for none
     * @param wind          how it moves in the wind
     * @param states        what is different in another status, e.g. empty for one that was collected. Null to keep
     *                      them, those that are not given stay as they are
     */
    @Builder
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Definition(
            String name,
            String title,
            BlockTypeType type,
            Shape shape,
            Map<TextureKey, Texture> textures,
            Box box,
            Box openBox,
            Boolean solid,
            Boolean autoClimbable,
            Double climbable,
            Double light,
            String lightColor,
            Wind wind,
            Map<String, State> states) {}

    /**
     * What is different in a status, null for what is like in the default status.
     *
     * @param textures replaces all textures of the same sides
     */
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record State(Shape shape, Map<TextureKey, Texture> textures, Box box, Boolean solid) {}

    /**
     * @param leafiness how much it flutters from 0 to 1
     * @param stability from 0 for one that bends easily to 1 for a rigid one
     */
    public record Wind(double leafiness, double stability) {}

    /** Lower and upper corner in a position, all values from 0 to 1. */
    public record Box(double x1, double y1, double z1, double x2, double y2, double z2) {

        /** Which of the 8 corners is at the upper x, y, z, in the order of the client. */
        private static final boolean[][] CORNERS = {
            {false, false, false}, {true, false, false}, {true, false, true}, {false, false, true},
            {false, true, false}, {true, true, false}, {true, true, true}, {false, true, true}
        };

        private static final double PRECISION = 1000;

        public Box {
            if (Math.min(x1, Math.min(y1, z1)) < 0
                    || Math.max(x2, Math.max(y2, z2)) > 1
                    || x1 >= x2
                    || y1 >= y2
                    || z1 >= z2) {
                throw new IllegalArgumentException("A box needs 0 <= lower < upper <= 1 for x, y and z");
            }
        }

        private List<Float> toOffsets() {
            List<Float> offsets = new ArrayList<>();
            for (boolean[] upper : CORNERS) {
                offsets.add((float) (upper[0] ? x2 - 1 : x1));
                offsets.add((float) (upper[1] ? y2 - 1 : y1));
                offsets.add((float) (upper[2] ? z2 - 1 : z1));
            }
            return offsets;
        }

        /** Empty for offsets that do not describe a box, e.g. of a slanted block. */
        private static Optional<Box> of(List<Float> offsets) {
            if (offsets == null || offsets.size() != CORNERS.length * 3) {
                return Optional.empty();
            }
            int last = (CORNERS.length - 2) * 3;
            try {
                Box box = new Box(
                        round(offsets.get(0)),
                        round(offsets.get(1)),
                        round(offsets.get(2)),
                        round(1 + offsets.get(last)),
                        round(1 + offsets.get(last + 1)),
                        round(1 + offsets.get(last + 2)));
                List<Float> expected = box.toOffsets();
                for (int index = 0; index < offsets.size(); index++) {
                    if (Math.abs(expected.get(index) - offsets.get(index)) > 1 / PRECISION) {
                        return Optional.empty();
                    }
                }
                return Optional.of(box);
            } catch (IllegalArgumentException e) {
                return Optional.empty();
            }
        }

        private static double round(double value) {
            return Math.round(value * PRECISION) / PRECISION;
        }
    }

    /**
     * @param created names that did not exist before
     * @param updated names that were changed
     */
    public record SaveResult(boolean preview, List<String> created, List<String> updated) {}

    /** @param total number of matches, more than returned if there was a limit */
    public record Listing(int total, List<Definition> blockTypes) {}

    /**
     * Block types whose name contains the query, by name.
     *
     * @param shape only those with this shape, null for all
     */
    public Listing list(WorldId collection, String query, Shape shape, int offset, int limit) {
        List<Definition> found = blockTypeService.findByWorldId(collection).stream()
                .filter(blockType ->
                        StringUtils.isBlank(query) || blockType.getName().contains(query))
                .map(BlockTypeLibraryService::toDefinition)
                .filter(definition -> shape == null || shape == definition.shape())
                .sorted(Comparator.comparing(Definition::name))
                .toList();
        return new Listing(
                found.size(), found.stream().skip(offset).limit(limit).toList());
    }

    public Optional<Definition> find(WorldId collection, String name) {
        return blockTypeService.findByBlockId(collection, name).map(BlockTypeLibraryService::toDefinition);
    }

    /**
     * Create or change block types. Nothing is saved if one of them is invalid.
     *
     * @param preview only check them
     */
    public SaveResult save(WorldId collection, List<Definition> definitions, boolean preview) {
        if (!collection.isCollection()) {
            throw new IllegalArgumentException("Block types belong to a collection, not to a world: " + collection);
        }
        List<String> errors = new ArrayList<>();
        Map<String, BlockType> changed = new LinkedHashMap<>();
        List<String> created = new ArrayList<>();
        List<String> updated = new ArrayList<>();
        Map<String, Boolean> knownTextures = new HashMap<>();
        for (Definition definition : definitions) {
            String name = definition.name();
            if (StringUtils.isBlank(name) || name.contains(":")) {
                errors.add("Name without a collection prefix expected: " + name);
                continue;
            }
            if (changed.containsKey(name)) {
                errors.add(name + " is given more than once");
                continue;
            }
            Optional<BlockType> existing =
                    blockTypeService.findByBlockId(collection, name).map(WBlockType::getPublicData);
            validate(collection, definition, existing.isEmpty(), knownTextures, errors);
            changed.put(name, apply(collection, definition, existing.orElseGet(() -> newBlockType(name))));
            (existing.isEmpty() ? created : updated).add(name);
        }
        if (!errors.isEmpty()) {
            throw new IllegalArgumentException(
                    "Nothing was saved. " + StringUtils.abbreviate(String.join("; ", errors), 2000));
        }
        if (!preview) {
            changed.forEach((name, blockType) -> blockTypeService.save(collection, name, blockType));
        }
        return new SaveResult(preview, created, updated);
    }

    private void validate(
            WorldId collection,
            Definition definition,
            boolean isNew,
            Map<String, Boolean> knownTextures,
            List<String> errors) {
        String name = definition.name();
        if (isNew && (definition.shape() == null || definition.textures() == null)) {
            errors.add(name + " is new and needs a shape and textures");
        }
        Map<String, State> states = definition.states() == null ? Map.of() : definition.states();
        states.forEach((status, state) -> {
            if (BlockUtil.isStatusDefault(status) || !BlockUtil.isStatus(status)) {
                errors.add(name + " has a state with an invalid name: " + status);
            } else if (state.shape() == null
                    && state.textures() == null
                    && state.box() == null
                    && state.solid() == null) {
                errors.add(name + " has a state without a difference: " + status);
            }
        });
        Stream.concat(Stream.of(definition.textures()), states.values().stream().map(State::textures))
                .filter(Objects::nonNull)
                .flatMap(textures -> textures.values().stream())
                .map(texture -> referenceOf(collection, texture.path()))
                .filter(path -> !knownTextures.computeIfAbsent(
                        path, key -> assetService.findByPath(collection, key).isPresent()))
                .forEach(path -> errors.add(name + " uses a missing texture: " + path));
    }

    private static BlockType newBlockType(String name) {
        return BlockType.builder()
                .name(name)
                .title(StringUtils.capitalize(name.replace('_', ' ')))
                .type(BlockTypeType.BLOCK)
                .initialStatus(BlockUtil.DEFAULT_STATUS)
                .modifiers(new HashMap<>())
                .build();
    }

    private static BlockType apply(WorldId collection, Definition definition, BlockType blockType) {
        if (definition.title() != null) {
            blockType.setTitle(definition.title());
        }
        if (definition.type() != null) {
            blockType.setType(definition.type());
        }
        if (blockType.getModifiers() == null) {
            blockType.setModifiers(new HashMap<>());
        }
        BlockModifier modifier =
                blockType.getModifiers().computeIfAbsent(BlockUtil.DEFAULT_STATUS, key -> new BlockModifier());
        applyVisibility(collection, definition, modifier);
        applyPhysics(definition, modifier);
        if (definition.openBox() != null) {
            blockType.getModifiers().put(BlockUtil.OPEN_STATUS, toOpenModifier(definition.openBox()));
        }
        if (definition.states() != null) {
            definition
                    .states()
                    .forEach((status, state) -> blockType.getModifiers().put(status, toModifier(collection, state)));
        }
        if (definition.light() != null) {
            modifier.setIllumination(
                    definition.light() <= 0
                            ? null
                            : IlluminationModifier.builder()
                                    .strength(definition.light())
                                    .color(StringUtils.defaultIfBlank(definition.lightColor(), "#ffffff"))
                                    .build());
        }
        return blockType;
    }

    private static BlockModifier toModifier(WorldId collection, State state) {
        BlockModifier modifier = new BlockModifier();
        if (state.shape() != null || state.textures() != null || state.box() != null) {
            modifier.setVisibility(VisibilityModifier.builder()
                    .shape(state.shape() == null ? null : state.shape().getTsIndex())
                    .textures(state.textures() == null ? null : toStored(collection, state.textures()))
                    .offsets(state.box() == null ? null : state.box().toOffsets())
                    .build());
        }
        if (state.solid() != null) {
            modifier.setPhysics(PhysicsModifier.builder().solid(state.solid()).build());
        }
        return modifier;
    }

    private static BlockModifier toOpenModifier(Box box) {
        BlockModifier modifier = new BlockModifier();
        modifier.setVisibility(
                VisibilityModifier.builder().offsets(box.toOffsets()).build());
        modifier.setPhysics(PhysicsModifier.builder().solid(false).build());
        return modifier;
    }

    private static void applyVisibility(WorldId collection, Definition definition, BlockModifier modifier) {
        VisibilityModifier visibility =
                modifier.getVisibility() == null ? new VisibilityModifier() : modifier.getVisibility();
        modifier.setVisibility(visibility);
        if (definition.shape() != null) {
            visibility.setShape(definition.shape().getTsIndex());
        }
        if (definition.box() != null) {
            visibility.setOffsets(definition.box().toOffsets());
        }
        if (definition.textures() != null) {
            visibility.setTextures(toStored(collection, definition.textures()));
        }
        if (definition.wind() != null) {
            visibility.setEffect(BlockEffect.WIND);
            modifier.setWind(WindModifier.builder()
                    .leafiness(definition.wind().leafiness())
                    .stability(definition.wind().stability())
                    .build());
        }
    }

    private static void applyPhysics(Definition definition, BlockModifier modifier) {
        PhysicsModifier physics = modifier.getPhysics() == null ? new PhysicsModifier() : modifier.getPhysics();
        modifier.setPhysics(physics);
        if (definition.solid() != null) {
            physics.setSolid(definition.solid());
        }
        if (definition.autoClimbable() != null) {
            physics.setAutoClimbable(definition.autoClimbable());
        }
        if (definition.climbable() != null) {
            physics.setClimbable(definition.climbable());
        }
    }

    private static Map<Integer, Object> toStored(WorldId collection, Map<TextureKey, Texture> textures) {
        Map<Integer, Object> stored = new LinkedHashMap<>();
        textures.forEach((key, texture) -> stored.put(key.getTsIndex(), toStored(collection, texture)));
        return stored;
    }

    /** The client reads enums of a texture as numbers. */
    private static Map<String, Object> toStored(WorldId collection, Texture texture) {
        Map<String, Object> stored = new LinkedHashMap<>();
        stored.put("path", referenceOf(collection, texture.path()));
        stored.put("backFaceCulling", !Boolean.TRUE.equals(texture.twoSided()));
        if (texture.transparency() != null) {
            stored.put("transparencyMode", texture.transparency().getTsIndex());
        }
        if (texture.opacity() != null) {
            stored.put("opacity", texture.opacity());
        }
        if (StringUtils.isNotBlank(texture.color())) {
            stored.put("color", texture.color());
        }
        return stored;
    }

    private static String referenceOf(WorldId collection, String path) {
        WorldCollection resolved = WorldCollection.of(collection, StringUtils.defaultString(path));
        return resolved.prefix() + ":" + resolved.path();
    }

    private static Definition toDefinition(WBlockType entity) {
        BlockType blockType = entity.getPublicData();
        Definition.DefinitionBuilder definition = Definition.builder()
                .name(entity.getName())
                .title(blockType.getTitle())
                .type(blockType.getType());
        BlockModifier modifier = blockType.getModifiers() == null
                ? null
                : blockType.getModifiers().get(BlockUtil.DEFAULT_STATUS);
        if (modifier == null) {
            return definition.build();
        }
        VisibilityModifier visibility = modifier.getVisibility();
        if (visibility != null) {
            definition
                    .shape(shapeOf(visibility.getShape()))
                    .textures(texturesOf(visibility.getTextures()))
                    .box(Box.of(visibility.getOffsets()).orElse(null));
        }
        BlockModifier open = blockType.getModifiers().get(BlockUtil.OPEN_STATUS);
        if (open != null && open.getVisibility() != null) {
            definition.openBox(Box.of(open.getVisibility().getOffsets()).orElse(null));
        }
        Map<String, State> states = new TreeMap<>();
        blockType.getModifiers().forEach((status, other) -> {
            if (!BlockUtil.isStatusDefault(status) && !BlockUtil.OPEN_STATUS.equals(status) && other != null) {
                states.put(status, toState(other));
            }
        });
        definition.states(states.isEmpty() ? null : states);
        PhysicsModifier physics = modifier.getPhysics();
        if (physics != null) {
            definition
                    .solid(physics.getSolid())
                    .autoClimbable(physics.getAutoClimbable())
                    .climbable(physics.getClimbable());
        }
        IlluminationModifier illumination = modifier.getIllumination();
        if (illumination != null) {
            definition.light(illumination.getStrength()).lightColor(illumination.getColor());
        }
        WindModifier wind = modifier.getWind();
        if (wind != null && visibility != null && visibility.getEffect() == BlockEffect.WIND) {
            definition.wind(new Wind(
                    ObjectUtils.getIfNull(wind.getLeafiness(), DEFAULT_WIND),
                    ObjectUtils.getIfNull(wind.getStability(), DEFAULT_WIND)));
        }
        return definition.build();
    }

    private static State toState(BlockModifier modifier) {
        VisibilityModifier visibility =
                modifier.getVisibility() == null ? new VisibilityModifier() : modifier.getVisibility();
        return new State(
                shapeOf(visibility.getShape()),
                visibility.getTextures() == null ? null : texturesOf(visibility.getTextures()),
                Box.of(visibility.getOffsets()).orElse(null),
                modifier.getPhysics() == null ? null : modifier.getPhysics().getSolid());
    }

    private static Map<TextureKey, Texture> texturesOf(Map<Integer, Object> stored) {
        Map<TextureKey, Texture> textures = new EnumMap<>(TextureKey.class);
        if (stored != null) {
            stored.forEach((index, value) -> Arrays.stream(TextureKey.values())
                    .filter(key -> key.getTsIndex() == index)
                    .findFirst()
                    .ifPresent(key -> textures.put(key, toTexture(value))));
        }
        return textures;
    }

    private static Texture toTexture(Object stored) {
        if (!(stored instanceof Map<?, ?> values)) {
            return new Texture(String.valueOf(stored), null, null, null, null);
        }
        Object transparency = values.get("transparencyMode");
        Object opacity = values.get("opacity");
        return new Texture(
                String.valueOf(values.get("path")),
                transparency instanceof Number mode
                        ? Arrays.stream(TransparencyMode.values())
                                .filter(candidate -> candidate.getTsIndex() == mode.intValue())
                                .findFirst()
                                .orElse(null)
                        : null,
                Boolean.FALSE.equals(values.get("backFaceCulling")) ? Boolean.TRUE : null,
                opacity instanceof Number number ? number.doubleValue() : null,
                values.get("color") instanceof String color ? color : null);
    }

    private static Shape shapeOf(Integer index) {
        return index == null
                ? null
                : Arrays.stream(Shape.values())
                        .filter(shape -> shape.getTsIndex() == index)
                        .findFirst()
                        .orElse(null);
    }
}
