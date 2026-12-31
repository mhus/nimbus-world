/**
 * Rules by which fences, walls and panes connect to their neighbors.
 */

import { BlockTypeType, Shape, TransparencyMode } from '@nimbus/shared';
import type { ClientBlock } from '../types';
import { hasOffsets, offsetAt } from './blockOffsets';

/** Highest step between two sloped fences that still belong together */
const MAX_STEP = 0.3;

/** Direction to a horizontal neighbor */
export interface Side {
  readonly x: number;
  readonly z: number;
}

export const SIDES: readonly Side[] = [
  { x: 1, z: 0 },
  { x: -1, z: 0 },
  { x: 0, z: 1 },
  { x: 0, z: -1 },
];

const shapeOf = (block: ClientBlock): Shape => block.currentModifier?.visibility?.shape ?? Shape.CUBE;

/** Whether a shape depends on the blocks next to it */
export function isConnectingShape(shape: Shape): boolean {
  return shape === Shape.FENCE || shape === Shape.POST_WALL || shape === Shape.PANE;
}

/**
 * Whether a block of a connecting shape reaches to its neighbor: another one of its kind,
 * a gate, or the closed side of a full cube.
 */
export function connectsTo(shape: Shape, neighbor: ClientBlock | undefined): boolean {
  if (!neighbor) {
    return false;
  }
  const other = shapeOf(neighbor);
  if (other === shape) {
    return true;
  }
  if (shape === Shape.FENCE || other === Shape.FENCE) {
    return shape === Shape.FENCE && (isGate(neighbor) || isFullCube(neighbor));
  }
  return isConnectingShape(other) || (shape === Shape.POST_WALL && isGate(neighbor)) || isFullCube(neighbor);
}

/**
 * Whether a block connects to its neighbor one block higher or lower: only if both are of the
 * same kind and moved corners bring them to the same height, e.g. the railing of a bridge.
 */
export function connectsOnSlope(shape: Shape, block: ClientBlock, neighbor: ClientBlock | undefined, side: Side): boolean {
  if (!neighbor || shapeOf(neighbor) !== shape || !(hasOffsets(block.block) || hasOffsets(neighbor.block))) {
    return false;
  }
  const x = (1 + side.x) / 2;
  const z = (1 + side.z) / 2;
  const height = block.block.position.y + offsetAt(block.block, x, 0, z)[1];
  const other = neighbor.block.position.y + offsetAt(neighbor.block, 1 - x, 0, 1 - z)[1];
  return Math.abs(height - other) <= MAX_STEP;
}

/** A gate has the type of a fence but its own shape. The server sends the name of the type. */
function isGate(block: ClientBlock): boolean {
  const type: unknown = block.blockType.type;
  return (type === BlockTypeType.FENCE || type === BlockTypeType[BlockTypeType.FENCE]) && !isConnectingShape(shapeOf(block));
}

function isFullCube(block: ClientBlock): boolean {
  const modifier = block.currentModifier;
  if (shapeOf(block) !== Shape.CUBE || !modifier?.physics?.solid || hasOffsets(block.block)) {
    return false;
  }
  // Leaves and other cut out textures have no closed side
  return Object.values(modifier.visibility?.textures ?? {}).every(
    (texture) => typeof texture === 'string' || !texture || (texture.transparencyMode ?? TransparencyMode.NONE) === TransparencyMode.NONE
  );
}

/**
 * Whether a chunk has a connecting block at its border to the chunk it is a neighbor of.
 *
 * @param side Direction from that chunk to the one with the blocks
 */
export function hasConnectingBlockAtBorder(blocks: Iterable<ClientBlock>, side: Side, chunkSize: number): boolean {
  const border = side.x + side.z > 0 ? 0 : chunkSize - 1;
  for (const block of blocks) {
    const position = side.x !== 0 ? block.block.position.x : block.block.position.z;
    const local = ((position % chunkSize) + chunkSize) % chunkSize;
    if (local === border && isConnectingShape(shapeOf(block))) {
      return true;
    }
  }
  return false;
}
