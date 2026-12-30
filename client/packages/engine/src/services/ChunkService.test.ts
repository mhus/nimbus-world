import type { AppContext } from '../AppContext';
import { ChunkService } from './ChunkService';

const CHUNK_SIZE = 32;

describe('ChunkService', () => {
  let service: ChunkService;
  let events: string[];
  let finishProcessing: Array<() => void>;

  const settle = () => new Promise(resolve => setTimeout(resolve, 0));
  const receive = (cx: number, cz: number) =>
    service.onChunkUpdate([
      { cx, cz, b: [{ position: { x: cx * CHUNK_SIZE, y: 0, z: cz * CHUNK_SIZE }, blockTypeId: 'n:s' }] },
    ] as never);

  beforeEach(() => {
    events = [];
    finishProcessing = [];
    const appContext = {
      worldInfo: { chunkSize: CHUNK_SIZE },
      config: { renderDistance: 1, unloadDistance: 2 },
      services: {
        blockType: {
          ensureGroupLoaded: () => new Promise<void>(resolve => finishProcessing.push(resolve)),
          preloadBlockTypes: async () => undefined,
          getBlockType: async () => ({ name: 'n:s', modifiers: { default: { visibility: { shape: 1 } } } }),
        },
      },
    } as unknown as AppContext;
    service = new ChunkService({ send: () => undefined } as never, appContext);
    for (const event of ['chunk:loaded', 'chunk:updated', 'chunk:unloaded']) {
      service.on(event, (chunk: { cx: number; cz: number }) => events.push(`${event} ${chunk.cx},${chunk.cz}`));
    }
    service.updateChunksAroundPosition(0, 0);
  });

  const load = async (cx: number, cz: number) => {
    const loading = receive(cx, cz);
    await settle();
    finishProcessing.pop()!();
    await loading;
  };

  it('loads and updates a chunk near the player', async () => {
    await load(0, 0);
    await load(0, 0);

    expect(events).toEqual(['chunk:loaded 0,0', 'chunk:updated 0,0']);
  });

  it('returns to the look of the block when the server removes its status', async () => {
    const door = {
      position: { x: 1, y: 0, z: 1 },
      blockTypeId: 'n:s',
      modifiers: { default: { physics: { solid: true } }, open: { physics: { solid: false } } },
    };
    const loading = service.onChunkUpdate([{ cx: 0, cz: 0, b: [door] }] as never);
    await settle();
    finishProcessing.pop()!();
    await loading;
    const solid = () => service.getBlockAt(1, 0, 1)?.currentModifier.physics?.solid;

    await service.onBlockProgressStatusUpdate({ cx: 0, cz: 0, s: { '1,0,1': 'open' } });
    expect(solid()).toBe(false);
    await service.onBlockProgressStatusUpdate({ cx: 0, cz: 0, s: { '1,0,1': '' } });
    expect(solid()).toBe(true);
  });

  it('does not update a chunk that was unloaded while its data was processed', async () => {
    await load(0, 0);
    const updating = receive(0, 0);
    await settle();
    service.updateChunksAroundPosition(1000, 0);
    finishProcessing.pop()!();
    await updating;

    expect(events).toEqual(['chunk:loaded 0,0', 'chunk:unloaded 0,0']);
    expect(service.getLoadedChunkCount()).toBe(0);
  });

  it('loads a chunk again if the player is back when its data is ready', async () => {
    await load(0, 0);
    const updating = receive(0, 0);
    await settle();
    service.updateChunksAroundPosition(1000, 0);
    service.updateChunksAroundPosition(0, 0);
    finishProcessing.pop()!();
    await updating;

    expect(events).toEqual(['chunk:loaded 0,0', 'chunk:unloaded 0,0', 'chunk:loaded 0,0']);
  });

  it('ignores a chunk that arrives after the player left', async () => {
    service.updateChunksAroundPosition(1000, 0);
    await receive(0, 0);

    expect(events).toEqual([]);
    expect(finishProcessing).toHaveLength(0);
  });

  it('updates a chunk that was loaded twice at the same time instead of replacing it', async () => {
    const first = receive(0, 0);
    const second = receive(0, 0);
    await settle();
    finishProcessing.forEach(finish => finish());
    await Promise.all([first, second]);

    expect(events).toEqual(['chunk:loaded 0,0', 'chunk:updated 0,0']);
  });
});
