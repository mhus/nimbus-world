package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.BlockModifier;
import de.mhus.nimbus.generated.types.PhysicsModifier;
import de.mhus.nimbus.generated.types.VisibilityModifier;
import lombok.experimental.UtilityClass;
import org.springframework.beans.BeanUtils;

/** Shallow copies of the generated modifiers, so that a change does not reach other blocks. */
@UtilityClass
class ModifierCopy {

    /** @param source null for a new one */
    static BlockModifier of(BlockModifier source) {
        return copy(source, new BlockModifier());
    }

    /** @param source null for a new one */
    static VisibilityModifier of(VisibilityModifier source) {
        return copy(source, new VisibilityModifier());
    }

    /** @param source null for a new one */
    static PhysicsModifier of(PhysicsModifier source) {
        return copy(source, new PhysicsModifier());
    }

    /** Only what it looks like, without its physics. */
    static BlockModifier lookOf(BlockModifier source) {
        BlockModifier look = new BlockModifier();
        look.setVisibility(of(source.getVisibility()));
        look.setIllumination(source.getIllumination());
        return look;
    }

    private static <T> T copy(T source, T target) {
        if (source != null) {
            BeanUtils.copyProperties(source, target);
        }
        return target;
    }
}
