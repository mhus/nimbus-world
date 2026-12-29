import { Color3 } from '@babylonjs/core';
import type { Scene, Texture } from '@babylonjs/core';
import { WaterMaterialPool } from './WaterMaterialPool';

jest.mock('@babylonjs/core', () => ({
  Color3: class {
    constructor(private r: number, private g: number, private b: number) {}
    toHexString() {
      return `${this.r},${this.g},${this.b}`;
    }
  },
  Vector2: class {},
}));
jest.mock('@babylonjs/materials', () => ({
  WaterMaterial: class {
    targets = [{ resetRefreshCounter: jest.fn() }, { resetRefreshCounter: jest.fn() }];
    dispose = jest.fn();
    getRenderTargetTextures = () => ({ data: this.targets, length: 2 });
  },
}));

describe('WaterMaterialPool', () => {
  const texture = {} as Texture;
  const isReflected = () => true;
  const blue = new Color3(0, 0, 1);
  const surface = (y: number, color = blue) => ({ y, color, bumpTexturePath: 'waves.png' });
  const settle = () => new Promise(resolve => setTimeout(resolve, 0));

  let pool: WaterMaterialPool;
  let frame: () => void;

  beforeEach(() => {
    const scene = {
      onBeforeRenderObservable: { add: (listener: () => void) => (frame = listener) },
    } as unknown as Scene;
    pool = new WaterMaterialPool(scene, async () => texture, isReflected);
  });

  it('shares the material between equal surfaces', () => {
    const first = pool.acquire(surface(62.5)).material;
    expect(pool.acquire(surface(62.5)).material).toBe(first);
    expect(pool.acquire(surface(60.5)).material).not.toBe(first);
    expect(pool.acquire(surface(62.5, new Color3(1, 0, 0))).material).not.toBe(first);
  });

  it('disposes the material with its last surface, but not the cached texture', async () => {
    const first = pool.acquire(surface(62.5));
    const second = pool.acquire(surface(62.5));
    await settle();
    expect(first.material.bumpTexture).toBe(texture);

    first.dispose();
    first.dispose();
    expect(first.material.dispose).not.toHaveBeenCalled();

    second.dispose();
    expect(first.material.dispose).toHaveBeenCalledTimes(1);
    expect(first.material.bumpTexture).toBeNull();
    expect(pool.acquire(surface(62.5)).material).not.toBe(first.material);
  });

  it('gives no texture to a material that is gone', async () => {
    const lease = pool.acquire(surface(62.5));
    lease.dispose();
    await settle();
    expect(lease.material.bumpTexture).toBeNull();
  });

  it('draws one reflection at a time, less often on request', () => {
    const targetsOf = (y: number) => (pool.acquire(surface(y)).material as any).targets;
    const resets = [...targetsOf(62.5), ...targetsOf(60.5)].map(t => t.resetRefreshCounter);
    const counts = () => resets.map(reset => reset.mock.calls.length);
    const sum = () => counts().reduce((a, b) => a + b, 0);

    frame();
    expect(sum()).toBe(0);
    frame();
    expect(sum()).toBe(1);
    for (let i = 0; i < 6; i++) frame();
    expect(counts()).toEqual([1, 1, 1, 1]);

    pool.setRefreshReduction(4);
    for (let i = 0; i < 8; i++) frame();
    expect(sum()).toBe(5);
  });
});
