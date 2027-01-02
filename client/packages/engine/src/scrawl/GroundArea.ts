/**
 * Surface of the ground in an area. An effect that lies on the ground has to follow it, a flat one disappears in
 * the next slope.
 */

import type { ClientBlock } from '../types/ClientBlock';
import type { EffectPosition } from './EffectPositions';

/** Where to look for the ground: steps up, and down for somebody who jumps or stands on an edge */
const SEARCH_UP = 2;
const SEARCH_DOWN = 5;

/** Index of the height of each top corner in the offsets of a block, in the order of CubeRenderer */
const TOP_CORNER_OFFSETS = [13, 16, 19, 22];

/** Only the corners of some tiles are outside of the circle, so this is nearly always enough */
const MAX_TRIES = 10;

/** Surface of one column: the heights of its corners (x,z), (x+1,z), (x+1,z+1), (x,z+1) */
export interface GroundTile {
  x: number;
  z: number;
  heights: [number, number, number, number];
}

export interface GroundSource {
  getBlockAt(x: number, y: number, z: number): ClientBlock | undefined;
}

/** Tiles of the ground that the circle touches, without the columns that have none near the center */
export function findGroundTiles(ground: GroundSource, center: EffectPosition, radius: number): GroundTile[] {
  const tiles: GroundTile[] = [];
  for (let x = Math.floor(center.x - radius); x <= Math.floor(center.x + radius); x++) {
    for (let z = Math.floor(center.z - radius); z <= Math.floor(center.z + radius); z++) {
      const dx = center.x - Math.min(Math.max(center.x, x), x + 1);
      const dz = center.z - Math.min(Math.max(center.z, z), z + 1);
      if (Math.hypot(dx, dz) >= radius) continue;
      const tile = findGroundTile(ground, x, Math.floor(center.y), z);
      if (tile) tiles.push(tile);
    }
  }
  return tiles;
}

/** Random place on the ground in the circle, undefined if there is no ground */
export function randomGroundPoint(
  tiles: GroundTile[],
  center: EffectPosition,
  radius: number,
  random: () => number = Math.random
): EffectPosition | undefined {
  for (let i = 0; i < MAX_TRIES && tiles.length > 0; i++) {
    const { x, z, heights } = tiles[Math.floor(random() * tiles.length)];
    const u = random();
    const v = random();
    const near = heights[0] * (1 - u) + heights[1] * u;
    const far = heights[3] * (1 - u) + heights[2] * u;
    const candidate = { x: x + u, y: near * (1 - v) + far * v, z: z + v };
    if (Math.hypot(candidate.x - center.x, candidate.z - center.z) <= radius) return candidate;
  }
  return undefined;
}

function findGroundTile(ground: GroundSource, x: number, y: number, z: number): GroundTile | undefined {
  let above = ground.getBlockAt(x, y + SEARCH_UP, z);
  for (let blockY = y + SEARCH_UP - 1; blockY >= y - SEARCH_DOWN; blockY--) {
    const block = ground.getBlockAt(x, blockY, z);
    if (block && isSolid(block) && !(above && isSolid(above))) {
      const offsets = block.block.offsets ?? block.currentModifier.visibility?.offsets;
      const heights = TOP_CORNER_OFFSETS.map((index) => blockY + 1 + (offsets?.[index] ?? 0));
      return { x, z, heights: heights as GroundTile['heights'] };
    }
    above = block;
  }
  return undefined;
}

function isSolid(block: ClientBlock): boolean {
  return block.currentModifier?.physics?.solid === true;
}
