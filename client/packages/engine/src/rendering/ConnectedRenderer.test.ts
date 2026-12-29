import { BlockTypeType, Shape } from '@nimbus/shared';
import type { ClientBlock } from '../types';
import type { RenderContext } from '../services/RenderService';
import type { TextureAtlas } from './TextureAtlas';
import { ConnectedRenderer, connectedBoxes } from './ConnectedRenderer';
import { connectsTo, hasConnectingBlockAtBorder } from './blockConnections';

const block = (x: number, z: number, shape: Shape, extra: Record<string, unknown> = {}): ClientBlock =>
  ({
    block: { position: { x, y: 0, z }, offsets: extra.offsets },
    blockType: { name: 'test', type: extra.type },
    currentModifier: {
      visibility: { shape, textures: { 0: { path: 'wood.png', transparencyMode: extra.transparencyMode } } },
      physics: { solid: extra.solid ?? true },
    },
  }) as unknown as ClientBlock;

const EAST = { x: 1, z: 0 };
const WEST = { x: -1, z: 0 };
const NORTH = { x: 0, z: -1 };

describe('connectsTo', () => {
  it('connects a fence to fences, gates and closed cubes only', () => {
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.FENCE))).toBe(true);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.CUBE))).toBe(true);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.CUBE, { type: BlockTypeType.FENCE, solid: false }))).toBe(true);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.CUBE, { type: 'FENCE', solid: false }))).toBe(true);
    expect(connectsTo(Shape.FENCE, undefined)).toBe(false);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.POST_WALL))).toBe(false);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.CROSS))).toBe(false);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.CUBE, { offsets: [0, 0.5, 0] }))).toBe(false);
    expect(connectsTo(Shape.FENCE, block(1, 0, Shape.CUBE, { transparencyMode: 1 }))).toBe(false);
  });

  it('connects walls and panes with each other', () => {
    expect(connectsTo(Shape.PANE, block(1, 0, Shape.POST_WALL))).toBe(true);
    expect(connectsTo(Shape.POST_WALL, block(1, 0, Shape.PANE))).toBe(true);
    expect(connectsTo(Shape.PANE, block(1, 0, Shape.FENCE))).toBe(false);
  });
});

describe('hasConnectingBlockAtBorder', () => {
  it('finds a fence only at the border that touches the other chunk, also at negative positions', () => {
    const fence = [block(-32, -20, Shape.FENCE)];

    expect(hasConnectingBlockAtBorder(fence, EAST, 32)).toBe(true);
    expect(hasConnectingBlockAtBorder(fence, WEST, 32)).toBe(false);
    expect(hasConnectingBlockAtBorder([block(-33, 0, Shape.FENCE)], WEST, 32)).toBe(true);
    expect(hasConnectingBlockAtBorder([block(-32, 0, Shape.CUBE)], EAST, 32)).toBe(false);
  });
});

describe('connectedBoxes', () => {
  it('draws a post and two rails per side for a fence', () => {
    expect(connectedBoxes(Shape.FENCE, [], false)).toHaveLength(1);
    const boxes = connectedBoxes(Shape.FENCE, [EAST, NORTH], false);
    expect(boxes).toHaveLength(5);
    expect(boxes[1]).toEqual({ min: [0.625, 0.375, 0.4375], max: [1, 0.5625, 0.5625] });
    expect(boxes[3]).toEqual({ min: [0.4375, 0.375, 0], max: [0.5625, 0.5625, 0.375] });
  });

  it('leaves out the post of a straight wall that carries nothing', () => {
    expect(connectedBoxes(Shape.POST_WALL, [EAST, WEST], false)).toEqual([
      { min: [0.5, 0, 0.3125], max: [1, 0.875, 0.6875] },
      { min: [0, 0, 0.3125], max: [0.5, 0.875, 0.6875] },
    ]);
    expect(connectedBoxes(Shape.POST_WALL, [EAST, WEST], true)).toHaveLength(3);
    expect(connectedBoxes(Shape.POST_WALL, [EAST, NORTH], false)).toHaveLength(3);
  });
});

describe('ConnectedRenderer', () => {
  it('shows the part of the texture at the place of the face', async () => {
    const atlas = { getTextureUV: async () => ({ u0: 0, v0: 0, u1: 0.5, v1: 0.5 }) } as unknown as TextureAtlas;
    const neighbor = block(11, 5, Shape.FENCE);
    const renderer = new ConnectedRenderer(atlas, (x, y, z) => (x === 11 && y === 0 && z === 5 ? neighbor : undefined));
    const faceData = { positions: [], normals: [], uvs: [], indices: [] };
    const context = { faceData, vertexOffset: 0 } as unknown as RenderContext;

    await renderer.render(context, block(10, 5, Shape.FENCE));

    // Post and two rails with six faces of four corners
    expect(context.vertexOffset).toBe(3 * 6 * 4);
    expect(faceData.positions.slice(0, 3)).toEqual([10.375, 1, 5.375]);
    expect(faceData.uvs.slice(0, 2)).toEqual([0.1875, 0.1875]);
    expect(Math.max(...faceData.uvs)).toBeLessThanOrEqual(0.5);
  });
});
