/**
 * StandingPlace - where someone stands after a teleport
 */

import type { ClientBlock } from '../../types';
import type { ChunkService } from '../ChunkService';
import { findStandingHeight } from './StandingPlace';

const column = (solid: number[], others: number[] = []): ChunkService => {
  const block = (y: number, isSolid: boolean) =>
    ({
      block: { position: { x: 0, y, z: 0 } },
      currentModifier: { visibility: { shape: 1 }, physics: { solid: isSolid } },
    }) as unknown as ClientBlock;
  return {
    getBlockAt: (x: number, y: number, z: number) => {
      if (x !== 0 || z !== 0) return undefined;
      return solid.includes(y) ? block(y, true) : others.includes(y) ? block(y, false) : undefined;
    },
  } as unknown as ChunkService;
};

describe('findStandingHeight', () => {
  // Ground at 2, a floor at 6 and a roof at 10
  const house = column([2, 6, 10]);

  it.each([
    ['on the floor inside', 7, 7],
    ['on the floor from a little above', 8.5, 7],
    ['on top of the block at the wanted height', 6, 7],
    ['on the roof', 11, 11],
    ['on the ground below the floor', 3, 3],
  ])('stands %s', (_, wanted, expected) => {
    expect(findStandingHeight(house, 0.5, wanted, 0.5)).toBe(expected);
  });

  it('knows no place far away from every surface', () => {
    expect(findStandingHeight(house, 0.5, 60, 0.5)).toBeUndefined();
    expect(findStandingHeight(house, 0.5, -20, 0.5)).toBeUndefined();
  });

  it('needs room for the whole person', () => {
    expect(findStandingHeight(column([2, 4, 5, 6, 7, 8]), 0.5, 3, 0.5)).toBeUndefined();
  });

  it('falls through blocks that are not solid', () => {
    expect(findStandingHeight(column([2], [3, 4]), 0.5, 4, 0.5)).toBe(3);
  });
});
