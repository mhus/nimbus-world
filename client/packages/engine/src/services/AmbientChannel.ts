import { getLogger } from '@nimbus/shared';

const logger = getLogger('AmbientChannel');

const FADE_IN_MS = 2000;
const FADE_OUT_MS = 1000;
const FADE_STEPS = 50;

/** Sound as far as a channel needs it, matches the sounds of Babylon.js. */
export interface AmbientSound {
  volume: number;
  play(): void;
  stop(): void;
}

export interface AmbientChannelHost {
  /** False until the browser allows sounds, the channel waits for resume() then. */
  isReady(): boolean;
  /** Volume the player has chosen, 0 to 1. */
  getMasterVolume(): number;
  load(path: string, loop: boolean): Promise<AmbientSound | null>;
}

export interface AmbientPath {
  path: string;
  loop: boolean;
  volume: number;
}

/**
 * Split a path with parameters, e.g. 'r:audio/ambient/forest.ogg?loop&volume=0.5'.
 * Without them a sound is played once with full volume.
 */
export function parseAmbientPath(soundPath: string): AmbientPath {
  const [path, query] = soundPath.trim().split('?', 2);
  const parameters = new URLSearchParams(query ?? '');
  const volume = parseFloat(parameters.get('volume') ?? '1');
  return {
    path,
    loop: parameters.has('loop') && parameters.get('loop') !== 'false',
    volume: Number.isNaN(volume) ? 1 : Math.max(0, Math.min(1, volume)),
  };
}

interface Playing {
  sound: AmbientSound;
  settings: AmbientPath;
  /** Last volume that was set, the sound itself reports it with a delay. */
  volume: number;
}

/** Plays one background sound at a time and fades between them. */
export class AmbientChannel {
  /** What should play, also while it is loaded or the browser does not allow sounds. */
  private wanted?: AmbientPath;
  private playing?: Playing;
  private fade?: { timer: ReturnType<typeof setInterval>; finish: () => void };
  /** Changes run one after the other, only the last wanted sound is started. */
  private changes: Promise<void> = Promise.resolve();

  constructor(
    private readonly name: string,
    private readonly host: AmbientChannelHost
  ) {}

  /** Play a sound instead of the current one, an empty path stops it. The same sound just goes on. */
  play(soundPath: string): Promise<void> {
    this.wanted = soundPath?.trim() ? parseAmbientPath(soundPath) : undefined;
    return this.resume();
  }

  /** Bring the channel to what is wanted, call it when the browser allows sounds. */
  resume(): Promise<void> {
    this.finishFade();
    this.changes = this.changes
      .then(() => this.apply())
      .catch(error => {
        logger.error('Failed to change ambient sound', { channel: this.name, error: (error as Error).message });
      });
    return this.changes;
  }

  updateVolume(): void {
    const { playing } = this;
    if (this.host.getMasterVolume() <= 0 || !playing) {
      void this.resume();
      return;
    }
    this.finishFade();
    this.setVolume(playing, this.targetVolume(playing.settings));
  }

  dispose(): void {
    this.wanted = undefined;
    this.finishFade();
    this.playing?.sound.stop();
    this.playing = undefined;
  }

  private async apply(): Promise<void> {
    const wanted = this.host.getMasterVolume() > 0 ? this.wanted : undefined;
    const current = this.playing;

    if (current && wanted && current.settings.path === wanted.path && current.settings.loop === wanted.loop) {
      current.settings = wanted;
      this.setVolume(current, this.targetVolume(wanted));
      return;
    }
    if (current) {
      this.playing = undefined;
      await this.fadeTo(current, 0, FADE_OUT_MS);
      current.sound.stop();
    }
    if (!wanted || !this.host.isReady()) {
      return;
    }

    const sound = await this.host.load(wanted.path, wanted.loop);
    if (!sound) {
      logger.warn('Ambient sound not available', { channel: this.name, path: wanted.path });
      return;
    }
    // Something else is wanted since the start of the download, its change follows
    if (wanted !== this.wanted) {
      return;
    }
    const started: Playing = { sound, settings: wanted, volume: 0 };
    this.setVolume(started, 0);
    sound.play();
    this.playing = started;
    // Not awaited: the next change interrupts it
    void this.fadeTo(started, this.targetVolume(wanted), FADE_IN_MS);
  }

  private targetVolume(settings: AmbientPath): number {
    return settings.volume * this.host.getMasterVolume();
  }

  private setVolume(playing: Playing, volume: number): void {
    playing.volume = volume;
    playing.sound.volume = volume;
  }

  private fadeTo(playing: Playing, volume: number, duration: number): Promise<void> {
    this.finishFade();
    return new Promise(resolve => {
      const start = playing.volume;
      let step = 0;
      const finish = () => {
        clearInterval(timer);
        this.fade = undefined;
        resolve();
      };
      const timer = setInterval(() => {
        step++;
        this.setVolume(playing, start + ((volume - start) * step) / FADE_STEPS);
        if (step >= FADE_STEPS) {
          finish();
        }
      }, duration / FADE_STEPS);
      this.fade = { timer, finish };
    });
  }

  private finishFade(): void {
    this.fade?.finish();
  }
}
