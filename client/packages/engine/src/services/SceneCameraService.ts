/**
 * SceneCameraService - Shows a scene with a camera of its own instead of the eyes of the player
 *
 * The player is only a spectator: every key or click ends it, so does a hit. The scene goes on without it, and what the
 * player looks at and does is the same as before.
 */

import { getLogger, i18n } from '@nimbus/shared';
import type { AppContext } from '../AppContext';
import type { CameraService } from './CameraService';
import type { PlayerService } from './PlayerService';
import { isHit, sceneViewAt, type CameraView, type SceneShot } from '../utils/sceneCamera';

const logger = getLogger('SceneCameraService');

/** Blocks between player and camera. Farther away the world may not be loaded. */
const MAX_DISTANCE = 48;
/** Part of the height of an entity where the face is */
const FACE_HEIGHT = 0.85;
const DEFAULT_HEIGHT = 1.8;
const BAR_HEIGHT = '9vh';
const SKIP_HINT = '¶en=Press any key to skip&de=Beliebige Taste zum Überspringen';
/** They do nothing on their own, or belong to the browser */
const IGNORED_KEYS = /^(Shift|Control|Alt|AltGraph|Meta|CapsLock|Dead|Unidentified|F\d+)$/;

/** Argument of the command, SceneCamera in world-life */
export interface SceneCameraData {
  worldId: string;
  shots: SceneShot[];
  /** Milliseconds after the beginning */
  endsAt: number;
}

interface Show {
  data: SceneCameraData;
  startedAt: number;
  health: number;
  bars: HTMLElement[];
}

export class SceneCameraService {
  private show?: Show;

  constructor(
    private readonly appContext: AppContext,
    private readonly cameraService: CameraService,
    private readonly playerService: PlayerService
  ) {}

  /** While the player sees something else the input belongs to it */
  isActive(): boolean {
    return this.show !== undefined && this.show.bars.length > 0;
  }

  /**
   * @returns false if the player is somewhere else
   */
  start(data: SceneCameraData): boolean {
    if (data.worldId !== this.appContext.worldInfo?.worldId || this.playerService.isPlayerDead() || !this.isNear(data)) {
      return false;
    }
    this.stop();
    this.show = { data, startedAt: performance.now(), health: this.getHealth(), bars: [] };
    window.addEventListener('keydown', this.onKeyDown, true);
    window.addEventListener('mousedown', this.onPress, true);
    window.addEventListener('touchstart', this.onPress, { capture: true, passive: false });
    logger.debug('Scene camera started', { shots: data.shots.length });
    return true;
  }

  stop(): void {
    if (!this.show) {
      return;
    }
    this.show.bars.forEach(bar => bar.remove());
    this.show = undefined;
    this.cameraService.showOwnView();
    window.removeEventListener('keydown', this.onKeyDown, true);
    window.removeEventListener('mousedown', this.onPress, true);
    window.removeEventListener('touchstart', this.onPress, true);
  }

  /** Called each frame, after the camera was placed for the player */
  update(): void {
    if (!this.show) {
      return;
    }
    const time = performance.now() - this.show.startedAt;
    const health = this.getHealth();
    if (time >= this.show.data.endsAt || isHit(this.show.health, health) || this.playerService.isPlayerDead()) {
      this.stop();
      return;
    }
    this.show.health = health;

    const view = sceneViewAt(this.show.data.shots, time, this.getPlayerView(), this.findFace);
    if (view) {
      this.cameraService.showView(view);
    } else {
      this.cameraService.showOwnView();
    }
    this.updateBars(view !== undefined);
  }

  private isNear(data: SceneCameraData): boolean {
    const player = this.playerService.getPosition();
    return data.shots.every(
      shot =>
        shot.x === undefined ||
        Math.hypot(shot.x - player.x, (shot.y ?? player.y) - player.y, (shot.z ?? player.z) - player.z) <= MAX_DISTANCE
    );
  }

  private getHealth(): number {
    return this.playerService.getVital('health')?.current ?? 0;
  }

  private getPlayerView(): CameraView {
    const position = this.cameraService.getPosition();
    const rotation = this.cameraService.getRotation();
    return { x: position.x, y: position.y, z: position.z, yaw: rotation.y, pitch: rotation.x };
  }

  private findFace = (entityId: string): { x: number; y: number; z: number } | undefined => {
    const entity = this.appContext.services.entity?.getAllEntities().find(candidate => candidate.id === entityId);
    if (!entity) {
      return undefined;
    }
    const height = entity.model?.dimensions?.walk?.height || DEFAULT_HEIGHT;
    const { x, y, z } = entity.currentPosition;
    return { x, y: y + height * FACE_HEIGHT, z };
  };

  private onKeyDown = (event: KeyboardEvent): void => {
    if (IGNORED_KEYS.test(event.key)) {
      return;
    }
    // Who was running when it began still holds the key
    this.take(event, !event.repeat);
  };

  private onPress = (event: Event): void => this.take(event, true);

  private take(event: Event, skip: boolean): void {
    if (!this.isActive()) {
      return;
    }
    event.preventDefault();
    event.stopImmediatePropagation();
    if (skip) {
      this.stop();
    }
  }

  /** Black bars like in a movie, they tell that this is not the own view */
  private updateBars(shown: boolean): void {
    const show = this.show!;
    if (!shown) {
      show.bars.forEach(bar => bar.remove());
      show.bars = [];
    } else if (show.bars.length === 0) {
      show.bars = [this.createBar('top'), this.createBar('bottom')];
      show.bars[1].textContent = i18n(SKIP_HINT);
    }
  }

  private createBar(side: 'top' | 'bottom'): HTMLElement {
    const bar = document.createElement('div');
    bar.style.cssText = `position: fixed; left: 0; right: 0; ${side}: 0; height: ${BAR_HEIGHT}; background: #000;
      color: #999; font: 14px sans-serif; display: flex; align-items: center; justify-content: center;
      z-index: 900; pointer-events: none;`;
    document.body.appendChild(bar);
    return bar;
  }

  dispose(): void {
    this.stop();
  }
}
