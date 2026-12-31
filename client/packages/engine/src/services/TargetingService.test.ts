import { DEFAULT_RANGE, TargetingService, getItemRange } from './TargetingService';

// The service brings the whole engine with it, only the modes are needed
jest.mock('./SelectService', () => ({ SelectMode: { ALL: 'ALL', BLOCK: 'BLOCK' } }));

const block = (x: number, name = 'w:stone') => ({ block: { position: { x, y: 0, z: 0 } }, blockType: { name } });
const entity = (x: number) => ({ id: 'e1', currentPosition: { x, y: 0, z: 0 } });

const createService = (aimed: any, target: any) => {
  const select = {
    getSelectedBlockFromPlayer: jest.fn(() => aimed),
    getSelectedEntityFromPlayer: jest.fn(() => target),
    getCurrentSelectedEntity: jest.fn(() => null),
    getCurrentSelectedBlock: jest.fn(() => null),
  };
  const player = { getPosition: () => ({ x: 0, y: 0, z: 0 }) };
  return { select, service: new TargetingService({ services: { select, player } } as any) };
};

describe('TargetingService', () => {
  it('reads the range of an item', () => {
    expect(getItemRange({ parameters: { range: '20' } } as any)).toBe(20);
    expect(getItemRange({ parameters: { range: '500' } } as any)).toBe(64);
    expect(getItemRange({ parameters: { range: 'far' } } as any)).toBe(DEFAULT_RANGE);
    expect(getItemRange(undefined)).toBe(DEFAULT_RANGE);
  });

  it('hits an entity within the range', () => {
    const { service, select } = createService(block(18), entity(12));
    expect(service.resolveTarget('BOTH', 20).type).toBe('entity');
    expect(select.getSelectedEntityFromPlayer).toHaveBeenCalledWith(20);
  });

  it('does not hit an entity behind a wall', () => {
    const { service } = createService(block(6), entity(12));
    expect(service.resolveTarget('ALL', 20)).toMatchObject({ type: 'block', position: { x: 6.5 } });
    expect(service.resolveTarget('ENTITY', 20).type).toBe('none');
  });

  it('aims at the end of the ray if nothing is hit', () => {
    const { service } = createService(block(19, '0'), null);
    expect(service.resolveTarget('ALL', 20).type).toBe('ground');
    expect(service.resolveTarget('BOTH', 20).type).toBe('none');
  });

  it('uses the current selection without a range', () => {
    const { service, select } = createService(block(19), entity(12));
    expect(service.resolveTarget('BOTH').type).toBe('none');
    expect(select.getSelectedEntityFromPlayer).not.toHaveBeenCalled();
  });
});
