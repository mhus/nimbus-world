package de.mhus.nimbus.world.generator.modelbuilder;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.Vector3Int;
import de.mhus.nimbus.generated.types.WorldInfo;
import de.mhus.nimbus.world.shared.layer.WLayer;
import de.mhus.nimbus.world.shared.world.WWorld;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import tools.jackson.databind.ObjectMapper;

/** Parts of plants whose blocks have their own geometry. The plants start at 0,10,0, also at a corner of 4 chunks. */
class PlantPartsTest {

    private static final int GROUND = 10;
    private static final String WOOD = "r:wood";
    private static final String LEAVES = "r:leaves";
    private static final int FIXED = 64;

    private final ModelBuilderService service = new ModelBuilderService(
            List.of(
                    new TrunkModelPartBuilder(),
                    new BranchesModelPartBuilder(),
                    new FoliageModelPartBuilder(),
                    new FrondsModelPartBuilder(),
                    new StrandsModelPartBuilder()),
            new ObjectMapper(),
            null);

    /** All positions with this x belong to the ground, null for none. */
    private Integer blockedX;

    private record Part(String type, Map<String, Object> parameters) {}

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4, 5, 6, 7, 8})
    void theTrunkIsClosedFromTheGroundToTheTop(long seed) throws ModelBuilderException {
        List<Block> blocks = build(
                seed,
                part("trunk", "blockType", WOOD, "heightFrom", 7, "heightTo", 9, "lean", 4, "bend", 1.5, "flare", 0.3));

        assertThat(blocks).hasSizeGreaterThan(6);
        assertThat(bottomOf(blocks.getFirst()).y()).isCloseTo(GROUND - 1.0, within(0.001));
        for (int index = 1; index < blocks.size(); index++) {
            Block lower = blocks.get(index - 1);
            Block upper = blocks.get(index);
            assertThat(bottomOf(upper).minus(topOf(lower)).length()).isLessThan(0.001);
            assertThat(upper.getOffsets().get(3))
                    .as("radius")
                    .isEqualTo(lower.getOffsets().get(0));
            assertThat(upper.getOffsets().subList(15, 18))
                    .as("axis")
                    .isEqualTo(lower.getOffsets().subList(12, 15));
        }
        assertThat(topOf(blocks.getLast()).y()).isBetween(GROUND + 7.0, GROUND + 9.0);
        assertThat(blocks)
                .allSatisfy(block -> assertThat(block.getPosition().getY()).isGreaterThanOrEqualTo(GROUND));
    }

    @Test
    void branchesStartInTheTrunkAndLeavesCoverTheirEnds() throws ModelBuilderException {
        List<Block> blocks = build(
                3,
                part("trunk", "blockType", WOOD, "height", 6),
                part("branches", "blockType", "r:branch", "count", 1, "start", 0.75, "length", 4, "rise", 0),
                part("foliage", "blockType", LEAVES, "at", "tips", "radius", 1.5));

        List<Block> branch = ofType(blocks, "r:branch");
        Vec3 start = bottomOf(branch.getFirst());
        Vec3 end = topOf(branch.getLast());
        assertThat(start.minus(new Vec3(0.5, GROUND + 4.5, 0.5)).length()).isLessThan(0.1);
        assertThat(end.minus(start).length()).isCloseTo(4, within(0.01));
        List<Block> leaves = ofType(blocks, LEAVES);
        assertThat(leaves).isNotEmpty().allSatisfy(leaf -> {
            // The center of the ball, relative to the block
            List<Float> offsets = leaf.getOffsets();
            Vec3 center = new Vec3(offsets.get(24), offsets.get(25), offsets.get(26)).plus(cornerOf(leaf));
            assertThat(center.minus(end).length()).isLessThan(0.001);
        });
    }

    @Test
    void foliageIsRoundAndClosed() throws ModelBuilderException {
        List<Block> blocks = build(
                4,
                part("trunk", "blockType", WOOD, "height", 6),
                part(
                        "foliage",
                        "blockType",
                        LEAVES,
                        "at",
                        "top",
                        "radius",
                        4,
                        "flatness",
                        1.0,
                        "roughness",
                        0,
                        "lift",
                        2));

        List<Block> leaves = ofType(blocks, LEAVES);
        assertThat(leaves).hasSizeBetween(60, 250);
        Vec3 center = new Vec3(0.5, GROUND + 8, 0.5);
        Map<Vector3Int, Vec3> corners = new HashMap<>();
        for (Block leaf : leaves) {
            for (int corner = 0; corner < 8; corner++) {
                Vector3Int place = place(leaf, corner);
                Vec3 moved = new Vec3(
                        place.getX() + leaf.getOffsets().get(corner * 3),
                        place.getY() + leaf.getOffsets().get(corner * 3 + 1),
                        place.getZ() + leaf.getOffsets().get(corner * 3 + 2));
                Vec3 other = corners.putIfAbsent(place, moved);
                assertThat(other == null ? moved : other).isEqualTo(moved);
            }
        }
        assertThat(corners.values())
                .allSatisfy(corner -> assertThat(corner.minus(center).length()).isLessThan(4.35));
        assertThat(leaves)
                .allSatisfy(leaf -> assertThat(leaf.getFaceVisibility()).isGreaterThanOrEqualTo(FIXED));
        // Hollow inside
        assertThat(leaves)
                .noneMatch(leaf -> cornerOf(leaf)
                                .plus(new Vec3(0.5, 0.5, 0.5))
                                .minus(center)
                                .length()
                        < 1.5);
    }

    @Test
    void frondsReachFromTheTopAndHangDown() throws ModelBuilderException {
        List<Block> blocks = build(
                5,
                part("trunk", "blockType", WOOD, "height", 6),
                part("fronds", "blockType", "r:frond", "count", 8, "length", 4, "rise", 40, "endRise", -60));

        List<Block> fronds = ofType(blocks, "r:frond");
        Vec3 top = new Vec3(0.5, GROUND + 6, 0.5);
        assertThat(fronds.stream().filter(frond -> startOf(frond).minus(top).length() < 0.001))
                .hasSizeBetween(6, 8);
        assertThat(fronds.stream().filter(frond -> frond.getOffsets().get(7) == 0))
                .as("tips")
                .hasSizeBetween(6, 8);
        assertThat(blocks.stream().map(Block::getPosition).distinct()).hasSameSizeAs(blocks);
    }

    @Test
    void aFrondOfOneBlockIsWideAtItsStart() throws ModelBuilderException {
        List<Block> fronds = build(
                5, part("fronds", "blockType", "r:frond", "count", 1, "length", 0.45, "width", 0.6, "endRise", 30));

        assertThat(fronds).hasSize(1);
        assertThat(fronds.getFirst().getOffsets().subList(6, 8)).containsExactly(0.6f, 0f);
    }

    @Test
    void strandsHangFromTheFoliageButNotIntoTheGround() throws ModelBuilderException {
        List<Block> blocks = build(
                6,
                part("trunk", "blockType", WOOD, "height", 6),
                part("foliage", "blockType", LEAVES, "at", "top", "radius", 3),
                part("strands", "blockType", "r:strand", "density", 1, "length", 20));

        List<Block> strands = ofType(blocks, "r:strand");
        assertThat(strands).hasSizeGreaterThan(20).allSatisfy(strand -> {
            Vec3 end = new Vec3(
                            strand.getOffsets().get(3),
                            strand.getOffsets().get(4),
                            strand.getOffsets().get(5))
                    .plus(cornerOf(strand));
            assertThat(end.y()).isLessThan(startOf(strand).y()).isGreaterThanOrEqualTo(GROUND + 0.9);
        });
    }

    @ParameterizedTest
    @ValueSource(longs = {1, 2, 3, 4})
    void aGnarledTrunkIsClosedButNotStraight(long seed) throws ModelBuilderException {
        List<Block> blocks = build(seed, part("trunk", "blockType", WOOD, "height", 7, "gnarl", 0.4));

        for (int index = 1; index < blocks.size(); index++) {
            assertThat(bottomOf(blocks.get(index))
                            .minus(topOf(blocks.get(index - 1)))
                            .length())
                    .isLessThan(0.001);
        }
        assertThat(blocks)
                .anySatisfy(block -> assertThat(
                                Math.hypot(topOf(block).x() - 0.5, topOf(block).z() - 0.5))
                        .isGreaterThan(0.1));
        assertThat(topOf(blocks.getLast()).y()).isCloseTo(GROUND + 7, within(0.01));
    }

    @Test
    void strandsHangFromTheBranchesOfADeadTree() throws ModelBuilderException {
        List<Block> blocks = build(
                5,
                part("trunk", "blockType", WOOD, "height", 7),
                part("branches", "blockType", "r:branch", "count", 4, "length", 4, "gnarl", 0.3),
                part("strands", "blockType", "r:lichen", "density", 1, "length", 1.5));

        assertThat(ofType(blocks, "r:lichen"))
                .hasSizeGreaterThan(5)
                .allSatisfy(strand -> assertThat(strand.getPosition().getY()).isGreaterThan(GROUND));
    }

    @Test
    void theGroundOnASlopeStays() throws ModelBuilderException {
        blockedX = 2;
        List<Block> blocks = build(
                8,
                part("foliage", "blockType", LEAVES, "at", "ground", "radius", 3),
                part("fronds", "blockType", "r:frond", "count", 8, "length", 5));

        assertThat(blocks).isNotEmpty().noneMatch(block -> block.getPosition().getX() == 2);
        assertThat(blocks).anyMatch(block -> block.getPosition().getX() > 2);
    }

    @Test
    void bushesNeedNoTrunkButBranchesDo() throws ModelBuilderException {
        assertThat(build(7, part("foliage", "blockType", LEAVES, "at", "ground", "count", 3, "spread", 1)))
                .isNotEmpty()
                .allSatisfy(leaf -> assertThat(leaf.getPosition().getY()).isGreaterThanOrEqualTo(GROUND));
        assertThatThrownBy(() -> build(7, part("branches", "blockType", WOOD))).hasMessageContaining("no trunk");
        assertThatThrownBy(() -> build(7, part("foliage", "blockType", LEAVES, "at", "sky")))
                .hasMessageContaining("sky");
        assertThatThrownBy(() -> build(7, part("fronds"))).hasMessageContaining("blockType");
    }

    private List<Block> build(long seed, Part... parts) throws ModelBuilderException {
        WorldInfo info = new WorldInfo();
        info.setChunkSize(16);
        WWorld world = WWorld.builder().worldId("earth:town").publicData(info).build();
        List<ModelBuilderModel.Step> steps = new ArrayList<>();
        List<ModelBuilderModel.StepDefinition> definitions = new ArrayList<>();
        for (Part part : parts) {
            steps.add(ModelBuilderModel.Step.builder().step(part.type()).build());
            definitions.add(ModelBuilderModel.StepDefinition.builder()
                    .name(part.type())
                    .type(part.type())
                    .parameters(part.parameters())
                    .build());
        }
        ModelBuilderContext context = service.buildModel(
                world,
                new WLayer(),
                ModelBuilderModel.builder()
                        .steps(steps)
                        .definitions(definitions)
                        .build(),
                Vector3Int.builder().x(0).y(GROUND).z(0).build(),
                Map.of(),
                new Random(seed),
                "plant",
                position -> blockedX != null && position.getX() == blockedX);
        return context.getChunkDataMap().values().stream()
                .flatMap(chunk -> chunk.getBlocks().stream())
                .map(layerBlock -> layerBlock.getBlock())
                .sorted((first, second) -> Double.compare(heightOf(first), heightOf(second)))
                .toList();
    }

    private static Part part(String type, Object... parameters) {
        Map<String, Object> values = new HashMap<>();
        for (int index = 0; index < parameters.length; index += 2) {
            values.put((String) parameters[index], parameters[index + 1]);
        }
        return new Part(type, values);
    }

    private static List<Block> ofType(List<Block> blocks, String type) {
        return blocks.stream()
                .filter(block -> block.getBlockTypeId().equals(type))
                .toList();
    }

    /** Wood from the bottom to the top. */
    private static double heightOf(Block block) {
        return WOOD.equals(block.getBlockTypeId())
                ? bottomOf(block).y()
                : block.getPosition().getY();
    }

    private static Vec3 cornerOf(Block block) {
        return new Vec3(
                block.getPosition().getX(),
                block.getPosition().getY(),
                block.getPosition().getZ());
    }

    private static Vec3 topOf(Block block) {
        List<Float> offsets = block.getOffsets();
        return cornerOf(block).plus(new Vec3(0.5 + offsets.get(6), 1 + offsets.get(7), 0.5 + offsets.get(8)));
    }

    private static Vec3 bottomOf(Block block) {
        List<Float> offsets = block.getOffsets();
        return cornerOf(block).plus(new Vec3(0.5 + offsets.get(9), offsets.get(10), 0.5 + offsets.get(11)));
    }

    private static Vec3 startOf(Block block) {
        List<Float> offsets = block.getOffsets();
        return cornerOf(block).plus(new Vec3(offsets.get(0), offsets.get(1), offsets.get(2)));
    }

    private static Vector3Int place(Block block, int corner) {
        int x = corner == 1 || corner == 2 || corner == 5 || corner == 6 ? 1 : 0;
        int z = corner == 2 || corner == 3 || corner == 6 || corner == 7 ? 1 : 0;
        return Vector3Int.builder()
                .x(block.getPosition().getX() + x)
                .y(block.getPosition().getY() + (corner >= 4 ? 1 : 0))
                .z(block.getPosition().getZ() + z)
                .build();
    }
}
