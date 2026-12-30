/**
 * SelectService - selecting blocks right in front of the player
 */

import { Vector3 } from '@babylonjs/core';
import type { AppContext } from '../AppContext';
import type { ClientBlock } from '../types';
import type { ChunkService } from './ChunkService';
import type { PlayerService } from './PlayerService';
import { SelectMode, SelectService } from './SelectService';

jest.mock('@babylonjs/gui', () => ({}));

const select = (blocks: Record<string, boolean>, eyesZ: number, mode = SelectMode.BLOCK): string | undefined => {
  const chunks = {
    getBlockAt: (x: number, y: number, z: number) => {
      const interactive = blocks[`${x},${y},${z}`];
      return interactive === undefined
        ? undefined
        : ({ block: { position: { x, y, z }, metadata: { interactive } } } as unknown as ClientBlock);
    },
  } as unknown as ChunkService;
  const service = new SelectService({ services: {} } as unknown as AppContext, chunks, { on: () => undefined } as unknown as PlayerService);
  const found = service.getSelectedBlock(mode, new Vector3(0.5, 1.6, eyesZ), new Vector3(0, 0, 0), 5);
  return found ? `z${found.block.position.z}` : undefined;
};

describe('SelectService', () => {
  const doorAndWall = { '0,1,1': true, '0,1,3': false };

  it('selects a door the player leans against', () => {
    expect(select(doorAndWall, 0.7)).toBe('z1');
    expect(select(doorAndWall, 0.7, SelectMode.INTERACTIVE)).toBe('z1');
  });

  it('skips other blocks that are too close', () => {
    expect(select({ '0,1,1': false, '0,1,3': false }, 0.7)).toBe('z3');
    expect(select({ '0,1,0': true, '0,1,3': false }, 0.2)).toBe('z3');
  });
});
