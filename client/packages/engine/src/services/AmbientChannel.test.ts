import { AmbientChannel, parseAmbientPath, type AmbientSound } from './AmbientChannel';

class FakeSound implements AmbientSound {
  /** Everything that was set, reading it returns an old value like Babylon.js does. */
  readonly volumes: number[] = [];
  plays = 0;
  stopped = false;
  constructor(readonly path: string, readonly loop: boolean) {}
  get volume() {
    return 1;
  }
  set volume(volume: number) {
    this.volumes.push(volume);
  }
  play() {
    this.plays++;
    this.stopped = false;
  }
  stop() {
    this.stopped = true;
  }
}

describe('AmbientChannel', () => {
  let sounds: FakeSound[];
  let ready: boolean;
  let master: number;
  let channel: AmbientChannel;

  beforeEach(() => {
    jest.useFakeTimers();
    sounds = [];
    ready = true;
    master = 0.5;
    channel = new AmbientChannel('test', {
      isReady: () => ready,
      getMasterVolume: () => master,
      load: async (path, loop) => {
        const sound = new FakeSound(path, loop);
        sounds.push(sound);
        return sound;
      },
    });
  });

  afterEach(() => jest.useRealTimers());

  const settle = () => jest.advanceTimersByTimeAsync(5000);

  it('reads the parameters of a path', () => {
    expect(parseAmbientPath('r:a.ogg')).toEqual({ path: 'r:a.ogg', loop: false, volume: 1 });
    expect(parseAmbientPath('r:a.ogg?loop')).toEqual({ path: 'r:a.ogg', loop: true, volume: 1 });
    expect(parseAmbientPath('r:a.ogg?volume=0.4&loop')).toEqual({ path: 'r:a.ogg', loop: true, volume: 0.4 });
  });

  it('fades in to the volume of the sound and the player', async () => {
    void channel.play('a.ogg?loop&volume=0.4');
    await settle();
    expect(sounds[0]).toMatchObject({ path: 'a.ogg', loop: true, plays: 1 });
    expect(sounds[0].volumes[0]).toBe(0);
    expect(Math.max(...sounds[0].volumes)).toBeCloseTo(0.2);
    expect(sounds[0].volumes.at(-1)).toBeCloseTo(0.2);

    master = 1;
    channel.updateVolume();
    expect(sounds[0].volumes.at(-1)).toBeCloseTo(0.4);
  });

  it('does not start the same sound again', async () => {
    void channel.play('a.ogg');
    await settle();
    void channel.play('a.ogg');
    await settle();
    expect(sounds).toHaveLength(1);
    expect(sounds[0].plays).toBe(1);
  });

  it('replaces and stops a sound', async () => {
    void channel.play('a.ogg');
    await settle();
    void channel.play('b.ogg');
    await settle();
    expect(sounds[0].stopped).toBe(true);
    expect(sounds[1].plays).toBe(1);

    void channel.play('');
    await settle();
    expect(sounds[1].stopped).toBe(true);
  });

  it('only plays the last one of fast changes', async () => {
    void channel.play('a.ogg');
    void channel.play('b.ogg');
    void channel.play('c.ogg');
    await settle();
    expect(sounds.filter(sound => sound.plays > 0 && !sound.stopped).map(sound => sound.path)).toEqual(['c.ogg']);
  });

  it('waits until the browser allows sounds', async () => {
    ready = false;
    void channel.play('a.ogg');
    await settle();
    expect(sounds).toHaveLength(0);
    ready = true;
    void channel.resume();
    await settle();
    expect(sounds[0].plays).toBe(1);
  });

  it('starts again after the volume was zero', async () => {
    void channel.play('a.ogg?loop');
    await settle();
    master = 0;
    channel.updateVolume();
    await settle();
    expect(sounds[0].stopped).toBe(true);
    master = 1;
    channel.updateVolume();
    await settle();
    expect(sounds[1].plays).toBe(1);
  });
});
