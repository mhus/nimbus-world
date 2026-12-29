import { GlowLayer } from '@babylonjs/core';
import type { Mesh, Scene } from '@babylonjs/core';
import type { AppContext } from '../AppContext';
import { RENDERING_GROUPS } from '../config/renderingGroups';
import { IlluminationService } from './IlluminationService';

jest.mock('@babylonjs/core', () => ({
  GlowLayer: jest.fn().mockImplementation(() => ({ isEnabled: true, dispose: jest.fn() })),
}));

const createMesh = () => {
  const listeners: Array<() => void> = [];
  return {
    name: 'mesh',
    onDisposeObservable: { addOnce: (listener: () => void) => listeners.push(listener) },
    dispose: () => listeners.forEach(listener => listener()),
  } as unknown as Mesh;
};

const createMaterial = (blend = false) => ({
  alpha: 1,
  emissiveColor: { r: 1, g: 0.5, b: 0.25 },
  emissiveTexture: { level: 2 },
  needAlphaBlendingForMesh: () => blend,
});

describe('IlluminationService', () => {
  let service: IlluminationService;
  let layer: any;

  const colorOf = (mesh: Mesh, material: ReturnType<typeof createMaterial>) => {
    const result = { set: jest.fn() };
    layer.customEmissiveColorSelector(mesh, {}, material, result);
    return result.set.mock.calls[0];
  };

  beforeEach(() => {
    const glowLayer = GlowLayer as unknown as jest.Mock;
    glowLayer.mockClear();
    service = new IlluminationService({} as Scene, {} as AppContext);
    layer = glowLayer.mock.results[0].value;
  });

  it('draws only the world into the glow map', () => {
    expect((GlowLayer as unknown as jest.Mock).mock.calls[0][2].renderingGroupId).toBe(
      RENDERING_GROUPS.WORLD
    );
  });

  it('lets a registered mesh glow in its emissive color', () => {
    const mesh = createMesh();
    service.registerMesh(mesh, '#ff8040');

    expect(colorOf(mesh, createMaterial())).toEqual([2, 1, 0.5, 1]);
  });

  it('draws other meshes black, so they hide the glow behind them', () => {
    const wall = createMesh();
    service.registerMesh(createMesh(), '#ffffff');

    expect(colorOf(wall, createMaterial())).toEqual([0, 0, 0, 1]);
  });

  it('lets the glow through transparent meshes', () => {
    expect(colorOf(createMesh(), createMaterial(true))).toEqual([0, 0, 0, 0]);
  });

  it('is only enabled while there are illuminated meshes', () => {
    const first = createMesh();
    const second = createMesh();
    expect(layer.isEnabled).toBe(false);

    service.registerMesh(first, '#ffffff');
    service.registerMesh(second, '#ffffff');
    service.unregisterMesh(first);
    expect(layer.isEnabled).toBe(true);

    second.dispose();
    expect(layer.isEnabled).toBe(false);
  });
});
