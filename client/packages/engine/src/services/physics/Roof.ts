/**
 * Roof - Whether someone is sheltered from the weather
 */

import type { ChunkService } from '../ChunkService';

/** Free blocks a person needs, the search starts above them */
const PERSON_HEIGHT = 2;

/** High enough for a hall, a bridge far above is no shelter */
const MAX_ROOF_HEIGHT = 32;

/**
 * @param chunkService loaded chunks
 * @param feet position of the feet in the world
 * @returns true if there is a solid block above the person
 */
export function isUnderRoof(chunkService: ChunkService, feet: { x: number; y: number; z: number }): boolean {
  const x = Math.floor(feet.x);
  const y = Math.floor(feet.y);
  const z = Math.floor(feet.z);
  for (let height = PERSON_HEIGHT; height <= MAX_ROOF_HEIGHT; height++) {
    if (chunkService.getBlockAt(x, y + height, z)?.currentModifier?.physics?.solid) {
      return true;
    }
  }
  return false;
}
