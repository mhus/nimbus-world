/**
 * StandingPlace - Finds the height at which someone can stand, e.g. on a floor inside of a house
 */

import type { ChunkService } from '../ChunkService';
import { SurfaceAnalyzer } from './SurfaceAnalyzer';

/** Blocks between the wanted height and the place. Farther away it is not what was meant. */
const MAX_DISTANCE = 3;

/**
 * Find the surface next to the wanted height with two free blocks above it. Below the wanted height is preferred, if
 * there is a block at the wanted height it is the top of it.
 *
 * @param chunkService loaded chunks
 * @param x world position
 * @param y wanted height of the feet
 * @param z world position
 * @returns height of the feet or undefined if there is no such place nearby
 */
export function findStandingHeight(chunkService: ChunkService, x: number, y: number, z: number): number | undefined {
  const blockX = Math.floor(x);
  const blockZ = Math.floor(z);
  const wantedY = Math.floor(y);

  const solidBlock = (blockY: number) => {
    const block = chunkService.getBlockAt(blockX, blockY, blockZ);
    return block?.currentModifier?.physics?.solid ? block : undefined;
  };
  const isFree = (feetY: number) => !solidBlock(feetY) && !solidBlock(feetY + 1);
  const surfaceBelow = (feetY: number): number | undefined => {
    const ground = solidBlock(feetY - 1);
    return ground && new SurfaceAnalyzer(chunkService).getBlockSurfaceHeight(ground, x, z);
  };

  // Down through the air, or up out of the blocks
  const step = isFree(wantedY) ? -1 : 1;
  for (let distance = 0; distance <= MAX_DISTANCE; distance++) {
    const feetY = wantedY + step * distance;
    const surface = isFree(feetY) ? surfaceBelow(feetY) : undefined;
    if (surface !== undefined) {
      return surface;
    }
  }
  return undefined;
}
