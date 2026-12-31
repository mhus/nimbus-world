/**
 * ConnectedRenderer - Renders fences, walls and panes
 *
 * Draws a post and an arm to each neighbor the block connects to. Textures keep their
 * scale: each face shows the part of the texture at its place in the block. Offsets of the
 * corners bend all parts, so a fence can follow a slope.
 */

import { getLogger, Shape } from '@nimbus/shared';
import type { TextureDefinition } from '@nimbus/shared';
import type { ClientBlock } from '../types';
import { BlockRenderer } from './BlockRenderer';
import { connectsOnSlope, connectsTo, SIDES } from './blockConnections';
import type { Side } from './blockConnections';
import { offsetAt } from './blockOffsets';
import type { RenderContext } from '../services/RenderService';
import type { AtlasUV, TextureAtlas } from './TextureAtlas';

const logger = getLogger('ConnectedRenderer');

/** Lower and upper corner in the block, from 0 to 1 */
export interface Box {
  min: [number, number, number];
  max: [number, number, number];
}

type BlockLookup = (x: number, y: number, z: number) => ClientBlock | undefined;

/** Sizes in 1/16 of a block */
interface Profile {
  postWidth: number;
  armWidth: number;
  /** Lower and upper side of the parts of an arm */
  arms: [number, number][];
}

const UNIT = 16;

const PROFILES: Partial<Record<Shape, Profile>> = {
  [Shape.FENCE]: { postWidth: 4, armWidth: 2, arms: [[6, 9], [12, 15]] },
  [Shape.POST_WALL]: { postWidth: 8, armWidth: 6, arms: [[0, 14]] },
  [Shape.PANE]: { postWidth: 2, armWidth: 2, arms: [[0, 16]] },
};

/** Corners of a face in the order of CubeRenderer, u and v of the texture at a corner */
interface Face {
  textureKeys: number[];
  normal: [number, number, number];
  corners: [number, number, number][];
  reverseWinding: boolean;
  uv: (x: number, y: number, z: number) => [number, number];
}

const FACES: Face[] = [
  { textureKeys: [1, 7, 0], normal: [0, 1, 0], corners: [[0, 1, 0], [1, 1, 0], [1, 1, 1], [0, 1, 1]], reverseWinding: false, uv: (x, _y, z) => [x, z] },
  { textureKeys: [2, 7, 0], normal: [0, -1, 0], corners: [[0, 0, 0], [0, 0, 1], [1, 0, 1], [1, 0, 0]], reverseWinding: false, uv: (x, _y, z) => [x, z] },
  { textureKeys: [3, 7, 0], normal: [-1, 0, 0], corners: [[0, 0, 0], [0, 0, 1], [0, 1, 1], [0, 1, 0]], reverseWinding: true, uv: (_x, y, z) => [z, 1 - y] },
  { textureKeys: [4, 7, 0], normal: [1, 0, 0], corners: [[1, 0, 1], [1, 0, 0], [1, 1, 0], [1, 1, 1]], reverseWinding: true, uv: (_x, y, z) => [1 - z, 1 - y] },
  { textureKeys: [5, 7, 0], normal: [0, 0, 1], corners: [[0, 0, 1], [1, 0, 1], [1, 1, 1], [0, 1, 1]], reverseWinding: true, uv: (x, y) => [x, 1 - y] },
  { textureKeys: [6, 7, 0], normal: [0, 0, -1], corners: [[1, 0, 0], [0, 0, 0], [0, 1, 0], [1, 1, 0]], reverseWinding: true, uv: (x, y) => [1 - x, 1 - y] },
];

/**
 * Parts of a block of a connecting shape.
 *
 * @param sides Sides it connects to
 * @param covered Whether there is a block above
 */
export function connectedBoxes(shape: Shape, sides: readonly Side[], covered: boolean): Box[] {
  const profile = PROFILES[shape];
  if (!profile) {
    return [];
  }
  const isWall = shape === Shape.POST_WALL;
  // A straight wall has no post, unless it carries something
  const straight = sides.length === 2 && sides[0].x === -sides[1].x && sides[0].z === -sides[1].z;
  const hasPost = !(isWall && straight && !covered);
  const half = profile.postWidth / 2;
  const start = hasPost ? UNIT / 2 + half : UNIT / 2;
  const arms = isWall && covered ? [[0, UNIT]] : profile.arms;

  const boxes: Box[] = [];
  if (hasPost) {
    boxes.push(box(UNIT / 2 - half, 0, UNIT / 2 - half, UNIT / 2 + half, UNIT, UNIT / 2 + half));
  }
  const low = (UNIT - profile.armWidth) / 2;
  const high = (UNIT + profile.armWidth) / 2;
  for (const side of sides) {
    const from = side.x + side.z > 0 ? start : 0;
    const to = side.x + side.z > 0 ? UNIT : UNIT - start;
    for (const [bottom, top] of arms) {
      boxes.push(side.x !== 0 ? box(from, bottom, low, to, top, high) : box(low, bottom, from, high, top, to));
    }
  }
  return boxes;
}

function box(x1: number, y1: number, z1: number, x2: number, y2: number, z2: number): Box {
  return { min: [x1 / UNIT, y1 / UNIT, z1 / UNIT], max: [x2 / UNIT, y2 / UNIT, z2 / UNIT] };
}

export class ConnectedRenderer extends BlockRenderer {
  /**
   * @param textureAtlas Atlas with the textures
   * @param getBlockAt Lookup of the neighbors, also in other chunks
   */
  constructor(
    private readonly textureAtlas: TextureAtlas,
    private readonly getBlockAt: BlockLookup
  ) {
    super();
  }

  async render(renderContext: RenderContext, block: ClientBlock): Promise<void> {
    const visibility = block.currentModifier?.visibility;
    const textures = visibility?.textures as Record<number, TextureDefinition | string> | undefined;
    if (!textures) {
      logger.warn('Block has no textures', { blockTypeId: block.blockType.name });
      return;
    }
    const shape = visibility?.shape ?? Shape.FENCE;
    const { x, y, z } = block.block.position;
    const sides = SIDES.filter(
      (side) =>
        connectsTo(shape, this.getBlockAt(x + side.x, y, z + side.z)) ||
        [y - 1, y + 1].some((level) =>
          connectsOnSlope(shape, block, this.getBlockAt(x + side.x, level, z + side.z), side)
        )
    );
    const boxes = connectedBoxes(shape, sides, this.getBlockAt(x, y + 1, z) !== undefined);

    for (const face of FACES) {
      const key = face.textureKeys.find((candidate) => textures[candidate]);
      const texture = key === undefined ? null : textures[key];
      const atlasUV = texture
        ? await this.textureAtlas.getTextureUV(typeof texture === 'string' ? { path: texture } : texture)
        : null;
      for (const part of boxes) {
        this.addFace(renderContext, block, part, face, atlasUV);
      }
    }
  }

  private addFace(renderContext: RenderContext, block: ClientBlock, part: Box, face: Face, atlasUV: AtlasUV | null): void {
    const faceData = renderContext.faceData;
    const origin = block.block.position;
    for (const corner of face.corners) {
      const x = corner[0] ? part.max[0] : part.min[0];
      const y = corner[1] ? part.max[1] : part.min[1];
      const z = corner[2] ? part.max[2] : part.min[2];
      const [offsetX, offsetY, offsetZ] = offsetAt(block.block, x, y, z);
      faceData.positions.push(origin.x + x + offsetX, origin.y + y + offsetY, origin.z + z + offsetZ);
      faceData.normals.push(...face.normal);
      const [u, v] = face.uv(x, y, z);
      if (atlasUV) {
        faceData.uvs.push(atlasUV.u0 + (atlasUV.u1 - atlasUV.u0) * u, atlasUV.v0 + (atlasUV.v1 - atlasUV.v0) * v);
      } else {
        faceData.uvs.push(u, v);
      }
    }
    const i = renderContext.vertexOffset;
    if (face.reverseWinding) {
      faceData.indices.push(i, i + 2, i + 1, i, i + 3, i + 2);
    } else {
      faceData.indices.push(i, i + 1, i + 2, i, i + 2, i + 3);
    }
    this.addWindAttributesAndColors(faceData, block.currentModifier, block.block, 4);
    renderContext.vertexOffset += 4;
  }
}
