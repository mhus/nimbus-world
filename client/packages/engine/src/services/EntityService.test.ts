import type { AppContext } from '../AppContext';
import { EntityService } from './EntityService';

describe('EntityService', () => {
  const originalFetch = global.fetch;
  let service: EntityService;
  let requests: string[];

  beforeEach(() => {
    requests = [];
    global.fetch = (async (url: string) => {
      requests.push(url);
      await new Promise(resolve => setTimeout(resolve, 0));
      return {
        ok: true,
        json: async () => (url.startsWith('model/') ? { id: 'princess' } : { name: 'mira', model: 'princess' }),
      };
    }) as never;
    service = new EntityService({
      services: {
        network: {
          getEntityUrl: (id: string) => `entity/${id}`,
          getEntityModelUrl: (id: string) => `model/${id}`,
        },
      },
    } as unknown as AppContext);
  });

  afterEach(() => {
    service.dispose();
    global.fetch = originalFetch;
  });

  it('gives all callers the same entity while it is loading', async () => {
    const [first, second] = await Promise.all([service.getEntity('mira'), service.getEntity('mira')]);

    expect(first).not.toBeNull();
    expect(second).toBe(first);
    expect(await service.getEntity('mira')).toBe(first);
    expect(requests.filter(url => url.startsWith('entity/'))).toHaveLength(1);
  });

  it('remembers the own model of somebody in another shape', async () => {
    const mira = (await service.getEntity('mira'))!;

    mira.entity.overlayModel = 'giant';
    service.reloadEntityModel('mira', 'giant');
    await new Promise(resolve => setTimeout(resolve, 5));
    expect(requests).toContain('model/giant');
    expect(mira.entity.model).toBe('princess');

    // Back again before the next shape is loaded
    const own = await service.getEntityModel('princess');
    mira.entity.overlayModel = 'wolf';
    service.reloadEntityModel('mira', 'wolf');
    mira.entity.overlayModel = undefined;
    service.reloadEntityModel('mira', mira.entity.model);
    await new Promise(resolve => setTimeout(resolve, 5));
    expect(mira.model).toBe(own);
  });
});
