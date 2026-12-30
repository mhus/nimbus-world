/**
 * FrondRenderer - Renders a part of a leaf along its midrib
 *
 * Several of them in a row form a palm frond, the branch of a conifer or a hanging twig. The two
 * halves of the leaf may hang down from the midrib. The texture is shown once per block, with the
 * midrib in its middle from the top to the bottom, and has to be visible from both sides.
 */

import { getLogger } from '@nimbus/shared';
import type { TextureDefinition } from '@nimbus/shared';
import type { ClientBlock } from '../types';
import { BlockRenderer } from './BlockRenderer';
import type { RenderContext } from '../services/RenderService';
import type { TextureAtlas } from './TextureAtlas';

const logger = getLogger('FrondRenderer');

type Point = [number, number, number];

/** Default is a flat leaf across the block */
const DEFAULT_OFFSETS = [0.5, 0.5, 0, 0.5, 0.5, 1, 0.5, 0.5, 0, 1, 0];

/**
 * Offsets of the block:
 * - [0,1,2]: start of the midrib, relative to the block
 * - [3,4,5]: end of the midrib
 * - [6], [7]: width of each half at the start and at the end
 * - [8]: how far a half hangs down for each block of its width
 * - [9], [10]: x and z of the level direction the first half points to, a unit vector
 */
export class FrondRenderer extends BlockRenderer {
  constructor(private readonly textureAtlas: TextureAtlas) {
    super();
  }

  async render(renderContext: RenderContext, block: ClientBlock): Promise<void> {
    const textures = block.currentModifier?.visibility?.textures as
      | Record<number, TextureDefinition | string>
      | undefined;
    const texture = textures?.[0] ?? textures?.[7];
    if (!texture) {
      logger.warn('Block has no textures', { blockTypeId: block.blockType.name });
      return;
    }
    const atlasUV = (await this.textureAtlas.getTextureUV(
      typeof texture === 'string' ? { path: texture } : texture
    )) ?? { u0: 0, v0: 0, u1: 1, v1: 1 };

    const given = block.block.offsets;
    const values = given && given.length >= DEFAULT_OFFSETS.length ? given : DEFAULT_OFFSETS;
    const { x, y, z } = block.block.position;
    const start: Point = [x + values[0], y + values[1], z + values[2]];
    const end: Point = [x + values[3], y + values[4], z + values[5]];
    const [startWidth, endWidth, sag, sideX, sideZ] = values.slice(6);

    const { faceData } = renderContext;
    const middle = (atlasUV.u0 + atlasUV.u1) / 2;
    for (const half of [1, -1]) {
      const edgeOf = (rib: Point, width: number): Point => [
        rib[0] + sideX * width * half,
        rib[1] - sag * width,
        rib[2] + sideZ * width * half,
      ];
      const corners = [start, end, edgeOf(end, endWidth), edgeOf(start, startWidth)];
      const edge = half > 0 ? atlasUV.u1 : atlasUV.u0;
      const normal = upwardNormal(start, end, edgeOf(start, 1));
      for (const corner of corners) {
        faceData.positions.push(...corner);
        faceData.normals.push(...normal);
      }
      faceData.uvs.push(middle, atlasUV.v0, middle, atlasUV.v1, edge, atlasUV.v1, edge, atlasUV.v0);
      const i = renderContext.vertexOffset;
      faceData.indices.push(i, i + 1, i + 2, i, i + 2, i + 3);
      this.addWindAttributesAndColors(faceData, block.currentModifier, block.block, corners.length);
      renderContext.vertexOffset += corners.length;
    }
  }
}

/** Unit vector perpendicular to the plane of three points, on its upper side */
function upwardNormal(origin: Point, first: Point, second: Point): Point {
  const [ax, ay, az] = first.map((value, axis) => value - origin[axis]);
  const [bx, by, bz] = second.map((value, axis) => value - origin[axis]);
  const normal: Point = [ay * bz - az * by, az * bx - ax * bz, ax * by - ay * bx];
  const length = Math.hypot(...normal);
  if (length === 0) {
    return [0, 1, 0];
  }
  const factor = (normal[1] < 0 ? -1 : 1) / length;
  return [normal[0] * factor, normal[1] * factor, normal[2] * factor];
}
