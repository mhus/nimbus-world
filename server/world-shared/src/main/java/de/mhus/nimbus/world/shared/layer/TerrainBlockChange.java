package de.mhus.nimbus.world.shared.layer;

import de.mhus.nimbus.generated.types.Vector3Int;

/**
 * Change of one position of a terrain.
 *
 * @param before null if there was no block
 * @param after  null if the block was removed
 */
public record TerrainBlockChange(Vector3Int position, LayerBlock before, LayerBlock after) {}
