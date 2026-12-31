import { ScrawlDebugger, describeOptions } from './ScrawlDebugger';

const entry = (executorId = 'executor_0', scriptId = 'n:weapon_beam') => ({
  executorId,
  scriptId,
  kind: 'Wait' as const,
});

const settled = async (promise: Promise<unknown>) => {
  let done = false;
  promise.then(() => (done = true));
  await new Promise((resolve) => setTimeout(resolve, 0));
  return done;
};

describe('ScrawlDebugger', () => {
  it('only watches scripts of the filter', () => {
    const scrawlDebugger = new ScrawlDebugger();
    expect(scrawlDebugger.isActiveFor('n:weapon_beam')).toBe(false);
    scrawlDebugger.start('trace', 'weapon');
    expect(scrawlDebugger.isActiveFor('n:weapon_beam')).toBe(true);
    expect(scrawlDebugger.isActiveFor('n:weather_fog')).toBe(false);
  });

  it('records without waiting in mode trace', async () => {
    const scrawlDebugger = new ScrawlDebugger();
    scrawlDebugger.start('trace');
    expect(await settled(scrawlDebugger.beforeStep(entry()))).toBe(true);
    expect(scrawlDebugger.getEntries()).toHaveLength(1);
  });

  it('releases one step at a time', async () => {
    const scrawlDebugger = new ScrawlDebugger();
    scrawlDebugger.start('step');
    const first = scrawlDebugger.beforeStep(entry('executor_0'));
    const second = scrawlDebugger.beforeStep(entry('executor_1'));
    expect(await settled(first)).toBe(false);

    expect(scrawlDebugger.step()?.executorId).toBe('executor_0');
    expect(await settled(first)).toBe(true);
    expect(await settled(second)).toBe(false);

    expect(scrawlDebugger.continue()).toBe(1);
    expect(await settled(second)).toBe(true);
    expect(scrawlDebugger.getStatus().mode).toBe('trace');
  });

  it('does not keep the steps of a cancelled executor', async () => {
    const scrawlDebugger = new ScrawlDebugger();
    scrawlDebugger.start('step');
    const step = scrawlDebugger.beforeStep(entry('executor_0'));
    scrawlDebugger.releaseExecutor('executor_0');
    expect(await settled(step)).toBe(true);
    expect(scrawlDebugger.getStatus().waiting).toHaveLength(0);
  });

  it('describes engine objects only by name', () => {
    class Mesh {}
    expect(describeOptions({ mesh: new Mesh(), color: '#fff', pos: { x: 1, y: 2, z: 3, w: 4 } })).toEqual({
      mesh: '[Mesh]',
      color: '#fff',
      pos: { x: 1, y: 2, z: 3 },
    });
  });
});
