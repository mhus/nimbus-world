package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import de.mhus.nimbus.generated.types.BlockEffect;
import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.BlockType;
import de.mhus.nimbus.generated.types.PhysicsModifier;
import de.mhus.nimbus.generated.types.Shape;
import de.mhus.nimbus.generated.types.TextureKey;
import de.mhus.nimbus.generated.types.TransparencyMode;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import de.mhus.nimbus.shared.types.WorldId;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Box;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Definition;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Texture;
import de.mhus.nimbus.world.shared.world.BlockTypeLibraryService.Wind;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class BlockTypeLibraryServiceTest {

    private static final WorldId MC = WorldId.of("@shared:mc").orElseThrow();

    private final WBlockTypeService blockTypeService = mock(WBlockTypeService.class);
    private final SAssetService assetService = mock(SAssetService.class);
    private final BlockTypeLibraryService service = new BlockTypeLibraryService(blockTypeService, assetService);

    @BeforeEach
    void setUp() {
        when(assetService.findByPath(MC, "mc:textures/fern.png")).thenReturn(Optional.of(new SAsset()));
    }

    @Test
    void createsAPlantWithTheValuesTheClientReads() {
        service.save(MC, List.of(plant("dead_bush")), false);

        BlockType saved = saved("dead_bush");
        assertThat(saved.getTitle()).isEqualTo("Dead bush");
        BlockModifier modifier = saved.getModifiers().get(BlockUtil.DEFAULT_STATUS);
        assertThat(modifier.getPhysics().getSolid()).isFalse();
        assertThat(modifier.getVisibility().getShape()).isEqualTo(Shape.CROSS.getTsIndex());
        assertThat(modifier.getVisibility().getTextures())
                .isEqualTo(Map.of(
                        0,
                        Map.of(
                                "path",
                                "mc:textures/fern.png",
                                "backFaceCulling",
                                false,
                                "transparencyMode",
                                TransparencyMode.ALPHA_TEST.getTsIndex())));
    }

    @Test
    void readsABoxAsItWasSaved() {
        service.save(MC, List.of(plant("dead_bush")), false);
        BlockType saved = saved("dead_bush");
        assertThat(saved.getModifiers()
                        .get(BlockUtil.DEFAULT_STATUS)
                        .getVisibility()
                        .getOffsets())
                .hasSize(24)
                .startsWith(0f, 0f, 0f)
                .endsWith(0f, -0.2f, 0f);
        when(blockTypeService.findByBlockId(MC, "dead_bush"))
                .thenReturn(Optional.of(
                        WBlockType.builder().name("dead_bush").publicData(saved).build()));

        assertThat(service.find(MC, "dead_bush").orElseThrow().box()).isEqualTo(new Box(0, 0, 0, 1, 0.8, 1));
        assertThatThrownBy(() -> new Box(0, 0, 0, 1, 0, 1)).hasMessageContaining("lower < upper");
    }

    @Test
    void canBePassedWhileItIsOpen() {
        Box open = new Box(0, 0, 0, 0.188, 1, 1);
        when(blockTypeService.findByBlockId(MC, "fern")).thenReturn(Optional.of(existing("fern")));
        service.save(MC, List.of(Definition.builder().name("fern").openBox(open).build()), false);

        BlockType saved = saved("fern");
        assertThat(saved.getModifiers().get(BlockUtil.OPEN_STATUS).getPhysics().getSolid())
                .isFalse();
        when(blockTypeService.findByBlockId(MC, "fern"))
                .thenReturn(Optional.of(
                        WBlockType.builder().name("fern").publicData(saved).build()));
        assertThat(service.find(MC, "fern").orElseThrow().openBox()).isEqualTo(open);
    }

    @Test
    void looksDifferentWhenItIsEmpty() {
        BlockTypeLibraryService.State empty =
                new BlockTypeLibraryService.State(null, plant("fern").textures(), new Box(0, 0, 0, 1, 0.5, 1), null);
        when(blockTypeService.findByBlockId(MC, "fern")).thenReturn(Optional.of(existing("fern")));
        service.save(
                MC,
                List.of(Definition.builder()
                        .name("fern")
                        .states(Map.of("empty", empty))
                        .build()),
                false);

        BlockType saved = saved("fern");
        BlockModifier modifier = saved.getModifiers().get("empty");
        assertThat(modifier.getPhysics()).isNull();
        assertThat(modifier.getVisibility().getShape()).isNull();
        when(blockTypeService.findByBlockId(MC, "fern"))
                .thenReturn(Optional.of(
                        WBlockType.builder().name("fern").publicData(saved).build()));
        BlockTypeLibraryService.State read =
                service.find(MC, "fern").orElseThrow().states().get("empty");
        assertThat(read.box()).isEqualTo(empty.box());
        assertThat(read.textures().values())
                .extracting(BlockTypeLibraryService.Texture::path)
                .containsExactly("mc:textures/fern.png");

        assertThatThrownBy(() -> service.save(
                        MC,
                        List.of(Definition.builder()
                                .name("fern")
                                .states(Map.of("default", empty))
                                .build()),
                        false))
                .hasMessageContaining("invalid name: default");
    }

    @Test
    void movesInTheWind() {
        Wind wind = new Wind(0.3, 0.95);
        when(blockTypeService.findByBlockId(MC, "fern")).thenReturn(Optional.of(existing("fern")));
        service.save(MC, List.of(Definition.builder().name("fern").wind(wind).build()), false);

        BlockType saved = saved("fern");
        assertThat(saved.getModifiers()
                        .get(BlockUtil.DEFAULT_STATUS)
                        .getVisibility()
                        .getEffect())
                .isEqualTo(BlockEffect.WIND);
        when(blockTypeService.findByBlockId(MC, "fern"))
                .thenReturn(Optional.of(
                        WBlockType.builder().name("fern").publicData(saved).build()));
        assertThat(service.find(MC, "fern").orElseThrow().wind()).isEqualTo(wind);
    }

    @Test
    void keepsOmittedValuesOfAnExistingOne() {
        when(blockTypeService.findByBlockId(MC, "fern")).thenReturn(Optional.of(existing("fern")));

        var result = service.save(
                MC, List.of(Definition.builder().name("fern").solid(false).build()), false);

        assertThat(result.updated()).containsExactly("fern");
        BlockModifier modifier = saved("fern").getModifiers().get(BlockUtil.DEFAULT_STATUS);
        assertThat(modifier.getPhysics().getSolid()).isFalse();
        assertThat(modifier.getPhysics().getClimbable()).isEqualTo(2.0);
        assertThat(modifier.getVisibility().getTextures()).isEqualTo(Map.of(0, "textures/old.png"));
    }

    @Test
    void savesNothingIfOneIsInvalid() {
        Definition missingTexture = Definition.builder()
                .name("rose")
                .shape(Shape.CROSS)
                .textures(Map.of(TextureKey.ALL, new Texture("textures/rose.png", null, null, null, null)))
                .build();
        Definition incomplete = Definition.builder().name("tulip").solid(true).build();

        assertThatThrownBy(() -> service.save(MC, List.of(plant("dead_bush"), missingTexture, incomplete), false))
                .hasMessageContaining("mc:textures/rose.png")
                .hasMessageContaining("tulip is new");
        verify(blockTypeService, never()).save(any(), any(), any());
    }

    @Test
    void previewSavesNothing() {
        assertThat(service.save(MC, List.of(plant("dead_bush")), true).created())
                .containsExactly("dead_bush");
        verify(blockTypeService, never()).save(any(), any(), any());
    }

    @Test
    void refusesAWorld() {
        WorldId world = WorldId.of("ymir:Mist").orElseThrow();
        assertThatThrownBy(() -> service.save(world, List.of(plant("fern")), false))
                .hasMessageContaining("collection");
    }

    @Test
    void listsWhatWasStored() {
        when(blockTypeService.findByWorldId(MC)).thenReturn(List.of(existing("stone"), existing("fern")));

        var listing = service.list(MC, null, Shape.CUBE, 0, 1);

        assertThat(listing.total()).isEqualTo(2);
        assertThat(listing.blockTypes()).singleElement().satisfies(definition -> {
            assertThat(definition.name()).isEqualTo("fern");
            assertThat(definition.textures().get(TextureKey.ALL).path()).isEqualTo("textures/old.png");
        });
    }

    private BlockType saved(String name) {
        ArgumentCaptor<BlockType> captor = ArgumentCaptor.forClass(BlockType.class);
        verify(blockTypeService).save(eq(MC), eq(name), captor.capture());
        return captor.getValue();
    }

    private static Definition plant(String name) {
        return Definition.builder()
                .name(name)
                .shape(Shape.CROSS)
                .textures(Map.of(
                        TextureKey.ALL,
                        new Texture("textures/fern.png", TransparencyMode.ALPHA_TEST, true, null, null)))
                .box(new Box(0, 0, 0, 1, 0.8, 1))
                .solid(false)
                .build();
    }

    private static WBlockType existing(String name) {
        BlockModifier modifier = new BlockModifier();
        modifier.setVisibility(VisibilityModifier.builder()
                .shape(Shape.CUBE.getTsIndex())
                .textures(new HashMap<>(Map.of(0, "textures/old.png")))
                .build());
        modifier.setPhysics(PhysicsModifier.builder().solid(true).climbable(2.0).build());
        return WBlockType.builder()
                .name(name)
                .publicData(BlockType.builder()
                        .name(name)
                        .modifiers(new HashMap<>(Map.of(BlockUtil.DEFAULT_STATUS, modifier)))
                        .build())
                .build();
    }
}
