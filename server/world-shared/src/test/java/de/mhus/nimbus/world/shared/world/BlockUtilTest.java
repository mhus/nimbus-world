package de.mhus.nimbus.world.shared.world;

import static org.assertj.core.api.Assertions.assertThat;

import de.mhus.nimbus.generated.types.Block;
import de.mhus.nimbus.generated.types.BlockModifier;
import java.util.Map;
import org.junit.jupiter.api.Test;

class BlockUtilTest {

    private final BlockModifier legacy = new BlockModifier();
    private final BlockModifier open = new BlockModifier();

    @Test
    void namesTheLegacyStatusDefault() {
        Block block = Block.builder()
                .status("0")
                .modifiers(Map.of("0", legacy, "open", open))
                .build();

        BlockUtil.normalizeStatus(block);

        assertThat(block.getStatus()).isEqualTo("default");
        assertThat(block.getModifiers()).containsOnlyKeys("default", "open");
        assertThat(block.getModifiers().get("default")).isSameAs(legacy);
    }

    @Test
    void keepsAnExistingDefaultModifier() {
        BlockModifier current = new BlockModifier();
        Block block = Block.builder()
                .modifiers(Map.of("0", legacy, "default", current))
                .build();

        BlockUtil.normalizeStatus(block);

        assertThat(block.getStatus()).isNull();
        assertThat(block.getModifiers()).containsOnlyKeys("default");
        assertThat(block.getModifiers().get("default")).isSameAs(current);
    }
}
