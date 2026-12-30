/**
 * CollisionDetector - walking against blocks with offsets, e.g. thin doors and slopes
 */

import { Vector3 } from '@babylonjs/core';
import type { ClientBlock } from '../../types';
import type { ChunkService } from '../ChunkService';
import { BlockContextAnalyzer } from './BlockContextAnalyzer';
import { CollisionDetector } from './CollisionDetector';
import type { PhysicsEntity } from './types';

type EntityDimensions = Parameters<CollisionDetector['resolveCollision']>[2];

const PERSON = { height: 1.8, width: 0.6, footprint: 0.3 } as EntityDimensions;

/** Offsets by corner: y of the four at the top, z of those at the front side */
const offsets = (top: number, front = 0): number[] => [
  ...[0, 0, 0], ...[0, 0, 0], ...[0, 0, front], ...[0, 0, front],
  ...[0, top, 0], ...[0, top, 0], ...[0, top, front], ...[0, top, front],
];

const world = (blocks: Record<string, { offsets?: number[]; physics?: object }>) => {
  const all = new Map<string, ClientBlock>();
  for (const [key, block] of Object.entries(blocks)) {
    const [x, y, z] = key.split(',').map(Number);
    all.set(key, {
      block: { position: { x, y, z }, offsets: block.offsets },
      currentModifier: { visibility: { shape: 1 }, physics: { solid: true, ...block.physics } },
    } as unknown as ClientBlock);
  }
  return { getBlockAt: (x: number, y: number, z: number) => all.get(`${x},${y},${z}`) } as unknown as ChunkService;
};

/** Whether someone at the start gets into the block at z = 1 */
const passes = (chunks: ChunkService, startY = 1): boolean => {
  const detector = new CollisionDetector(chunks, new BlockContextAnalyzer(chunks));
  const start = new Vector3(0.5, startY, 0.65);
  const entity = {
    entityId: 'player',
    position: start,
    lastBlockPos: start.clone(),
    velocity: new Vector3(0, 0, 1),
    rotation: new Vector3(0, 0, 0),
    grounded: true,
  } as unknown as PhysicsEntity;
  return detector.resolveCollision(entity, new Vector3(0.5, startY, 0.8), PERSON).z > start.z;
};

describe('CollisionDetector with offsets', () => {
  const thin = { offsets: offsets(0, -0.8) };

  it('stops at a thin door of two blocks', () => {
    expect(passes(world({ '0,0,0': {}, '0,1,1': thin, '0,2,1': thin }))).toBe(false);
  });

  it('passes the same door if it is not solid', () => {
    const open = { ...thin, physics: { solid: false } };

    expect(passes(world({ '0,0,0': {}, '0,1,1': open, '0,2,1': open }))).toBe(true);
  });

  it('stops at a closed gate that must not be climbed', () => {
    expect(passes(world({ '0,0,0': {}, '0,1,1': { ...thin, physics: { autoClimbable: false } } }))).toBe(false);
  });

  it('steps on a low slab even if it must not be climbed', () => {
    const slab = { offsets: offsets(-0.95), physics: { autoClimbable: false } };

    expect(passes(world({ '0,0,0': {}, '0,1,1': slab }))).toBe(true);
  });

  it('walks up one block from a slope', () => {
    const slope = { offsets: offsets(-0.4) };

    expect(passes(world({ '0,1,0': slope, '0,2,1': slope }), 1.6)).toBe(true);
  });
});
