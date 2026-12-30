package de.mhus.nimbus.world.shared.gameplay;

import de.mhus.nimbus.generated.types.Vector3Int;
import java.util.Locale;
import java.util.Optional;
import lombok.RequiredArgsConstructor;
import org.apache.commons.lang3.StringUtils;

/** Where an item lies next to the block it was dropped on, server parameter "location" of the action drop.item. */
@RequiredArgsConstructor
public enum DropLocation {
    TOP(0, 1, 0),
    BOTTOM(0, -1, 0),
    LEFT(-1, 0, 0),
    RIGHT(1, 0, 0),
    FRONT(0, 0, 1),
    BACK(0, 0, -1);

    private final int dx;
    private final int dy;
    private final int dz;

    /** Place of the item at a block. */
    public Vector3Int itemAt(int x, int y, int z) {
        return Vector3Int.builder().x(x + dx).y(y + dy).z(z + dz).build();
    }

    /** The block of an item. */
    public Vector3Int blockOf(int x, int y, int z) {
        return Vector3Int.builder().x(x - dx).y(y - dy).z(z - dz).build();
    }

    /** Value of the server parameter. */
    public String parameter() {
        return name().toLowerCase(Locale.ROOT);
    }

    /** Location of a server parameter, TOP without a value and empty for an unknown one. */
    public static Optional<DropLocation> of(String parameter) {
        if (StringUtils.isBlank(parameter)) return Optional.of(TOP);
        try {
            return Optional.of(valueOf(parameter.trim().toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }
}
