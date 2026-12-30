package de.mhus.nimbus.world.generator.blocks.generator;

import de.mhus.nimbus.generated.types.Block;

/** Takes the blocks of an {@link EditCachePainter} instead of the edit cache, e.g. to write them all at once. */
public interface BlockSink {

    /** @param block block at its world position */
    void write(Block block, String groupId);

    boolean exists(int x, int y, int z);
}
