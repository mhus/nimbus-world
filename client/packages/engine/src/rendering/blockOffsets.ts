/**
 * Moved corners of blocks. The offsets of a block hold x, y and z of its 8 corners: the lower
 * ones at (0,0), (1,0), (1,1) and (0,1) in x and z, then the upper ones in the same order.
 */

import type { Block } from '@nimbus/shared';

/** Index of a corner by its x, y and z, each 0 or 1 */
const cornerIndex = (x: number, y: number, z: number): number => y * 4 + (z ? 3 - x : x);

export function hasOffsets(block: Block): boolean {
  return block.offsets?.some((offset) => offset) ?? false;
}

/**
 * How far a point in a block is moved by the corners around it.
 *
 * @param x Place in the block, from 0 to 1, like y and z
 */
export function offsetAt(block: Block, x: number, y: number, z: number): [number, number, number] {
  const result: [number, number, number] = [0, 0, 0];
  const offsets = block.offsets;
  if (!offsets) {
    return result;
  }
  for (const cornerX of [0, 1]) {
    for (const cornerY of [0, 1]) {
      for (const cornerZ of [0, 1]) {
        const share = (cornerX ? x : 1 - x) * (cornerY ? y : 1 - y) * (cornerZ ? z : 1 - z);
        const index = cornerIndex(cornerX, cornerY, cornerZ) * 3;
        for (let axis = 0; axis < 3; axis++) {
          result[axis] += share * (offsets[index + axis] ?? 0);
        }
      }
    }
  }
  return result;
}
