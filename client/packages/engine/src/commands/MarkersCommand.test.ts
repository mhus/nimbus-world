import { MarkersCommand } from './MarkersCommand';

describe('MarkersCommand', () => {
  const setMarkers = jest.fn();
  const mapMarkers = new Map();
  const command = new MarkersCommand({ mapMarkers, services: { compass: { setMarkers } } } as any);

  beforeEach(() => setMarkers.mockClear());

  it('replaces the markers of the group', () => {
    const marker = { id: 'one', group: 'custom', x: 1, z: -2, label: 'X', color: 'blue' };
    command.execute(['custom', JSON.stringify([marker])]);
    expect(setMarkers).toHaveBeenCalledWith('custom', [marker]);
  });

  it('keeps the markers for a compass that is created later', () => {
    const appContext = { mapMarkers: new Map(), services: {} } as any;
    expect(new MarkersCommand(appContext).execute(['custom', '[]'])).not.toHaveProperty('error');
    expect(appContext.mapMarkers.get('custom')).toEqual([]);
  });

  it('removes the markers of the group with an empty array', () => {
    command.execute(['custom', '[]']);
    expect(setMarkers).toHaveBeenCalledWith('custom', []);
  });

  it('rejects anything but an array', () => {
    expect(command.execute(['custom', '{'])).toHaveProperty('error');
    expect(command.execute(['custom', '{}'])).toHaveProperty('error');
    expect(command.execute(['custom'])).toHaveProperty('error');
    expect(setMarkers).not.toHaveBeenCalled();
  });
});
