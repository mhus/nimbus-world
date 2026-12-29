import { Mesh } from '@babylonjs/core';
import { Shape } from '@nimbus/shared';
import type { AppContext } from '../AppContext';
import type { ClientChunk } from '../types';
import type { MaterialService } from './MaterialService';
import { RenderService } from './RenderService';

jest.mock('@babylonjs/gui', () => ({}));
jest.mock('@babylonjs/materials', () => ({}));

type Listener = (data: unknown) => void;

const block = (x: number, path: string) => ({
  block: { position: { x, y: 0, z: 0 }, blockTypeId: path },
  blockType: { name: path },
  currentModifier: { visibility: { shape: Shape.CUBE, textures: { 0: { path } } } },
});

describe('RenderService', () => {
  const chunk = {
    cx: 0,
    cz: 0,
    blocks: new Map([
      ['a', block(0, 'a.png')],
      ['b', block(2, 'b.png')],
    ]),
  } as unknown as ClientChunk;

  let listeners: Record<string, Listener>;
  let materials: Array<(error?: Error) => void>;
  let created: number;
  let disposed: number;
  let service: RenderService;

  const settle = () => new Promise(resolve => setTimeout(resolve, 0));

  beforeEach(() => {
    listeners = {};
    materials = [];
    created = 0;
    disposed = 0;
    jest.spyOn(Mesh.prototype, 'dispose').mockImplementation(() => {
      disposed++;
    });
    const appContext = {
      services: {
        blockType: {},
        chunk: {
          on: (event: string, listener: Listener) => (listeners[event] = listener),
          getChunk: () => undefined,
          getBlockAt: () => undefined,
        },
      },
    } as unknown as AppContext;
    const materialService = {
      getMaterialKey: (modifier: { visibility: { textures: Record<number, { path: string }> } }) =>
        modifier.visibility.textures[0].path,
      getMaterial: () =>
        new Promise((resolve, reject) => {
          materials.push(error => (error ? reject(error) : resolve({})));
        }),
    } as unknown as MaterialService;
    const atlas = {
      getTextureUV: async () => ({ u0: 0, v0: 0, u1: 1, v1: 1 }),
    };
    const scene = { onBeforeRenderObservable: { add: jest.fn() } };
    service = new RenderService(scene as never, appContext, materialService, atlas as never);
    const internal = service as unknown as { createMesh: (name: string) => Mesh };
    internal.createMesh = name => {
      created++;
      return new Mesh(name, null as never);
    };
  });

  afterEach(() => jest.restoreAllMocks());

  it('keeps no mesh when the chunk is unloaded while it is drawn', async () => {
    const rendering = service.renderChunk(chunk);
    await settle();
    materials[0]();
    await settle();
    expect(created).toBe(1);

    listeners['chunk:unloaded']({ cx: 0, cz: 0 });
    materials[1]();
    await rendering;

    expect(disposed).toBe(created);
    expect(service.getStats().renderedChunks).toBe(0);
  });

  it('keeps no mesh when the chunk is unloaded before the next material group', async () => {
    const rendering = service.renderChunk(chunk);
    await settle();
    materials[0]();
    listeners['chunk:unloaded']({ cx: 0, cz: 0 });
    await rendering;

    expect(created).toBe(1);
    expect(disposed).toBe(1);
  });

  it('keeps no mesh when drawing fails', async () => {
    const rendering = service.renderChunk(chunk);
    await settle();
    materials[0]();
    await settle();
    materials[1](new Error('no material'));

    await expect(rendering).rejects.toThrow();
    expect(disposed).toBe(1);
  });

  it('keeps the meshes of a loaded chunk until it is unloaded', async () => {
    const rendering = service.renderChunk(chunk);
    await settle();
    materials[0]();
    await settle();
    materials[1]();
    await rendering;
    expect(created).toBe(2);
    expect(disposed).toBe(0);

    listeners['chunk:unloaded']({ cx: 0, cz: 0 });
    expect(disposed).toBe(2);
  });
});
