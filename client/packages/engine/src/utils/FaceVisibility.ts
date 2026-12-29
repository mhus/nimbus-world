/**
 * Face visibility of blocks in a loaded chunk.
 *
 * The server hides faces that are covered by a neighbor. When a block is removed or replaced
 * afterwards, the faces it covered have to become visible again.
 */

import { BlockTypeType, FaceFlag, FaceVisibilityHelper, type BlockType, type Vector3 } from '@nimbus/shared';
import type { ClientBlock } from '../types/ClientBlock';
import { getBlockPositionKey } from './BlockModifierMerge';

const COVERING_TYPES = [BlockTypeType.GROUND, BlockTypeType.PATH, BlockTypeType.BLOCK];

/** Offset to a neighbor and the face of this neighbor that points back. */
const NEIGHBORS: ReadonlyArray<readonly [number, number, number, FaceFlag]> = [
  [0, 1, 0, FaceFlag.BOTTOM],
  [0, -1, 0, FaceFlag.TOP],
  [1, 0, 0, FaceFlag.LEFT],
  [-1, 0, 0, FaceFlag.RIGHT],
  [0, 0, 1, FaceFlag.BACK],
  [0, 0, -1, FaceFlag.FRONT],
];

/**
 * Whether blocks of this type hide the faces of their neighbors, same rule as on the server.
 * The server delivers the type as number or as enum name.
 */
export function coversFaces(blockType: BlockType): boolean {
  const type: unknown = blockType.type;
  return COVERING_TYPES.some((covering) => type === covering || type === BlockTypeType[covering]);
}

/**
 * Show the faces that point to the given position.
 * Neighbors in other chunks need no change, faces at the chunk boundary are never hidden.
 */
export function uncoverNeighborFaces(blocks: ReadonlyMap<string, ClientBlock>, position: Vector3): void {
  for (const [dx, dy, dz, face] of NEIGHBORS) {
    const neighbor = blocks.get(getBlockPositionKey(position.x + dx, position.y + dy, position.z + dz))?.block;
    if (neighbor?.faceVisibility == null || FaceVisibilityHelper.isFixed(neighbor.faceVisibility)) {
      continue;
    }
    neighbor.faceVisibility = FaceVisibilityHelper.setVisible(neighbor.faceVisibility, face);
  }
}
