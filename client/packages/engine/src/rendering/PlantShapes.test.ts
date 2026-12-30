import { Shape } from '@nimbus/shared';
import type { ClientBlock } from '../types';
import type { RenderContext } from '../services/RenderService';
import type { TextureAtlas } from './TextureAtlas';
import { CubeRenderer } from './CubeRenderer';
import { CylinderRenderer } from './CylinderRenderer';
import { FrondRenderer } from './FrondRenderer';

const atlas = { getTextureUV: async () => ({ u0: 0, v0: 0, u1: 0.5, v1: 0.5 }) } as unknown as TextureAtlas;

const block = (shape: Shape, offsets?: number[]): ClientBlock =>
  ({
    block: { position: { x: 10, y: 5, z: -3 }, offsets },
    blockType: { name: 'test' },
    currentModifier: { visibility: { shape, textures: { 0: { path: 'leaf.png' } } } },
  }) as unknown as ClientBlock;

const newContext = () => {
  const faceData = { positions: [] as number[], normals: [] as number[], uvs: [] as number[], indices: [] as number[] };
  return { faceData, context: { faceData, vertexOffset: 0 } as unknown as RenderContext };
};

const points = (values: number[]): number[][] =>
  Array.from({ length: values.length / 3 }, (_, i) => values.slice(i * 3, i * 3 + 3));

describe('CylinderRenderer', () => {
  it('draws the ends perpendicular to their axis', async () => {
    const { faceData, context } = newContext();
    // Level segment along x with a radius of 0.25
    const offsets = [-0.25, 0, -0.25, -0.25, 0, -0.25, 0.5, -0.5, 0, -0.5, 0.5, 0, 1, 0, 0, 1, 0, 0];

    await new CylinderRenderer(atlas).render(context, block(Shape.CYLINDER, offsets));

    const all = points(faceData.positions);
    expect(new Set(all.map((point) => point[0].toFixed(6)))).toEqual(new Set(['10.000000', '11.000000']));
    const distances = all.map((point) => Math.hypot(point[1] - 5.5, point[2] + 2.5));
    // All but the centers of the two ends are on the surface
    expect(distances.filter((distance) => Math.abs(distance - 0.25) > 1e-6)).toEqual([0, 0]);
  });

  it('stays upright without axes', async () => {
    const { faceData, context } = newContext();
    await new CylinderRenderer(atlas).render(context, block(Shape.CYLINDER));
    expect(new Set(points(faceData.positions).map((point) => point[1]))).toEqual(new Set([5, 6]));
  });
});

describe('CubeRenderer', () => {
  it('lights a part of a round body like its surface', async () => {
    const { faceData, context } = newContext();
    const offsets = [...new Array(24).fill(0), 0.5, -2, 0.5];

    await new CubeRenderer(atlas).renderSingleFace(context, block(Shape.CUBE, offsets), 1);

    const normals = points(faceData.normals);
    expect(normals).toHaveLength(4);
    normals.forEach((normal) => {
      expect(Math.hypot(...normal)).toBeCloseTo(1);
      expect(Math.abs(normal[0])).toBeCloseTo(0.5 / Math.hypot(0.5, 3, 0.5));
    });
  });
});

describe('FrondRenderer', () => {
  it('draws both halves hanging down from the midrib', async () => {
    const { faceData, context } = newContext();
    const offsets = [0, 0.5, 0.5, 1, 0.5, 0.5, 0.4, 0.2, 0.5, 0, 1];

    await new FrondRenderer(atlas).render(context, block(Shape.FROND, offsets));

    expect(context.vertexOffset).toBe(8);
    const all = points(faceData.positions);
    expect(all[0]).toEqual([10, 5.5, -2.5]);
    expect(all[3][1]).toBeCloseTo(5.3);
    expect(all[3][2]).toBeCloseTo(-2.1);
    expect(all[7][2]).toBeCloseTo(-2.9);
    points(faceData.normals).forEach((normal) => expect(normal[1]).toBeGreaterThan(0));
    expect(Math.max(...faceData.uvs)).toBe(0.5);
  });
});
