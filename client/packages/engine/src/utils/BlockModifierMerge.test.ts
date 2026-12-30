/**
 * BlockModifierMerge - effect normalization
 *
 * The server delivers BlockEffect as a number, a numeric string or the enum name,
 * depending on how the block type was written: Java writes the name, imported assets
 * may carry the raw number. Everything downstream expects the number - MaterialService
 * builds its material key with Number(effect), so an unnormalized name would become
 * 'eff:NaN' and silently drop the shader.
 */

import { BlockEffect } from '@nimbus/shared';
import type { Block, BlockType } from '@nimbus/shared';
import type { AppContext } from '../AppContext.js';
import { mergeBlockModifier, clearModifierCache } from './BlockModifierMerge';

const appContext = { worldInfo: {} } as unknown as AppContext;

const block = (): Block => ({ x: 0, y: 0, z: 0 }) as unknown as Block;

const blockType = (visibility: Record<string, unknown>): BlockType =>
  ({
    name: 'test_block',
    initialStatus: 'default',
    modifiers: { default: { visibility } },
  }) as unknown as BlockType;

const textureEffect = (type: BlockType): unknown => {
  const textures = mergeBlockModifier(appContext, block(), type).visibility?.textures as
    | Record<string, { effect?: unknown }>
    | undefined;
  return textures?.['0']?.effect;
};

describe('BlockModifierMerge effect normalization', () => {
  beforeEach(() => {
    clearModifierCache();
  });

  it('normalizes a texture-level effect name without a visibility-level effect', () => {
    // Migration 003 turned the stored 2 into "WIND"; bamboo carries it per texture
    const type = blockType({ textures: { '0': { path: 'bamboo.png', effect: 'WIND' } } });

    expect(textureEffect(type)).toBe(BlockEffect.WIND);
  });

  it('normalizes a texture-level numeric string', () => {
    const type = blockType({ textures: { '0': { path: 'bamboo.png', effect: '2' } } });

    expect(textureEffect(type)).toBe(BlockEffect.WIND);
  });

  it('normalizes a visibility-level effect name and passes it down to textures', () => {
    const type = blockType({
      effect: 'UNDULATION',
      textures: { '0': { path: 'seaweed.png' } },
    });

    const modifier = mergeBlockModifier(appContext, block(), type);

    expect(modifier.visibility?.effect).toBe(BlockEffect.UNDULATION);
    expect(textureEffect(type)).toBe(BlockEffect.UNDULATION);
  });

  it('keeps a texture-level effect when the visibility level carries a different one', () => {
    const type = blockType({
      effect: 'UNDULATION',
      textures: { '0': { path: 'bamboo.png', effect: 'WIND' } },
    });

    expect(textureEffect(type)).toBe(BlockEffect.WIND);
  });

  it('drops NONE and unknown names rather than passing them on', () => {
    expect(textureEffect(blockType({ textures: { '0': { path: 'x.png', effect: 'NONE' } } }))).toBeUndefined();
    expect(textureEffect(blockType({ textures: { '0': { path: 'x.png', effect: 'NOPE' } } }))).toBeUndefined();
  });
});

describe('BlockModifierMerge placement defaults', () => {
  beforeEach(() => {
    clearModifierCache();
  });

  it('applies offsets and rotation of the type to every block, not only to the first one', () => {
    const type = blockType({ offsets: [0, 0.5, 0], rotation: { x: 0, y: 90 } });
    const first = block();
    const second = block();

    mergeBlockModifier(appContext, first, type);
    mergeBlockModifier(appContext, second, type);

    expect(first.offsets).toEqual([0, 0.5, 0]);
    expect(second.offsets).toEqual([0, 0.5, 0]);
    expect(second.rotation).toEqual({ x: 0, y: 90 });
  });

  it('keeps the offsets of the block', () => {
    const own = { ...block(), offsets: [0, 0.2, 0] } as unknown as Block;

    mergeBlockModifier(appContext, own, blockType({ offsets: [0, 0.5, 0] }));

    expect(own.offsets).toEqual([0, 0.2, 0]);
  });
});

describe('BlockModifierMerge legacy default status', () => {
  const legacyBlock = (status?: unknown): Block =>
    ({ ...block(), status, modifiers: { '0': { visibility: { shape: 26 } } } }) as unknown as Block;

  beforeEach(() => {
    clearModifierCache();
  });

  it.each([undefined, 'default', '0', 0])('uses the modifier 0 of a block with status %p', status => {
    const modifier = mergeBlockModifier(appContext, legacyBlock(status), blockType({ shape: 1 }));

    expect(modifier.visibility?.shape).toBe(26);
  });

  it('prefers the modifier default', () => {
    const both = legacyBlock();
    both.modifiers!['default'] = { visibility: { shape: 5 } };

    expect(mergeBlockModifier(appContext, both, blockType({ shape: 1 })).visibility?.shape).toBe(5);
  });

  it('uses the modifier 0 of a block type', () => {
    const type = { name: 'old', modifiers: { '0': { visibility: { shape: 7 } } } } as unknown as BlockType;

    expect(mergeBlockModifier(appContext, block(), type).visibility?.shape).toBe(7);
  });

  it('does not take the world status 0 for a status of its own', () => {
    const world = { worldInfo: { status: 0 } } as unknown as AppContext;

    expect(mergeBlockModifier(world, legacyBlock(), blockType({ shape: 1 })).visibility?.shape).toBe(26);
  });
});

describe('BlockModifierMerge placement of a status', () => {
  const closed = [0, 0, 0];
  const open = [0.5, 0, 0];
  const door = {
    name: 'door',
    modifiers: { default: { visibility: { offsets: closed } }, open: { visibility: { offsets: open, rotation: { x: 0, y: 0 } } } },
  } as unknown as BlockType;

  beforeEach(() => {
    clearModifierCache();
  });

  it('changes the offsets with the status and back', () => {
    const placed = { ...block(), rotation: { x: 0, y: 90 } } as Block;

    mergeBlockModifier(appContext, placed, door);
    expect(placed.offsets).toEqual(closed);
    mergeBlockModifier(appContext, placed, door, 'open');
    expect(placed.offsets).toEqual(open);
    expect(placed.rotation).toEqual({ x: 0, y: 90 });
    mergeBlockModifier(appContext, placed, door);
    expect(placed.offsets).toEqual(closed);
  });

  it('returns to the own offsets of the block', () => {
    const own = [0, 0.2, 0];
    const placed = { ...block(), offsets: own } as unknown as Block;

    mergeBlockModifier(appContext, placed, door, 'open');
    expect(placed.offsets).toEqual(open);
    mergeBlockModifier(appContext, placed, door);
    expect(placed.offsets).toEqual(own);
  });

  it('turns a block by the rotation of its own modifier', () => {
    const placed = {
      ...block(),
      rotation: { x: 0, y: 90 },
      modifiers: { open: { visibility: { rotation: { x: 0, y: 180 } } } },
    } as unknown as Block;

    mergeBlockModifier(appContext, placed, door, 'open');
    expect(placed.rotation).toEqual({ x: 0, y: 180 });
    mergeBlockModifier(appContext, placed, door);
    expect(placed.rotation).toEqual({ x: 0, y: 90 });
  });
});
