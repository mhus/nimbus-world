import { VitalsCommand } from './VitalsCommand';

describe('VitalsCommand', () => {
  it('shows only what the server sends, with its options', async () => {
    const vitals = new Map<string, any>();
    const player = {
      getVitals: () => [...vitals.values()],
      setVital: (vital: any) => vitals.set(vital.type, vital),
      removeVital: (type: string) => vitals.delete(type),
    };
    const command = new VitalsCommand({ services: { player } } as any);

    await command.execute([{ type: 'health', current: 50, max: 100 }, { type: 'adrenaline', current: 100, max: 100, options: 'p' }]);
    expect(vitals.get('adrenaline').options).toBe('p');

    await command.execute([{ type: 'health', current: 60, max: 100 }]);
    expect([...vitals.keys()]).toEqual(['health']);
  });
});
