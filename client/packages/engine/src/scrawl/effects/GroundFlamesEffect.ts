/**
 * GroundFlamesEffect - small flames everywhere on an area of the ground
 *
 * The flames follow the ground and stay inside of the circle, so they show where it hurts. With other colors it is
 * frost or a poisonous haze.
 */

import { getLogger } from '@nimbus/shared';
import { Color3, Color4, Constants, ParticleSystem, RawTexture, Vector3, type Scene } from '@babylonjs/core';
import { RENDERING_GROUPS } from '../../config/renderingGroups';
import type { EffectPosition } from '../EffectPositions';
import { findGroundTiles, randomGroundPoint } from '../GroundArea';
import { ScrawlEffectHandler } from '../ScrawlEffectHandler';
import type { ScrawlExecContext } from '../ScrawlExecContext';

const logger = getLogger('GroundFlamesEffect');

/** New flames per second and square block */
const DENSITY = 9;

/** New flames per second of a big area */
const MAX_RATE = 1500;

/** The longest life of a flame in seconds */
const MAX_LIFE = 0.8;

const TEXTURE_SIZE = 32;

export interface GroundFlamesOptions {
  /** Center of the area on the ground */
  position: EffectPosition;

  /** Radius in blocks, take area_radius of the item */
  radius: number;

  /** Seconds the area burns, take area_duration of the item */
  duration: number;

  /** Color of the flames as hex string, default #ff5a1a */
  color?: string;

  /** Color of a new flame as hex string, default #ffe08a */
  coreColor?: string;

  /** Height of the flames in blocks, default 1 */
  height?: number;
}

/**
 * Usage:
 * ```json
 * {
 *   "kind": "Play",
 *   "effectId": "groundFlames",
 *   "ctx": { "position": "$place", "radius": 3, "duration": 5, "color": "#ff5a1a" }
 * }
 * ```
 */
export class GroundFlamesEffect extends ScrawlEffectHandler<GroundFlamesOptions> {
  private particles: ParticleSystem | null = null;
  private timer: ReturnType<typeof setTimeout> | null = null;
  private finish: (() => void) | null = null;

  async execute(ctx: ScrawlExecContext): Promise<void> {
    const { position, radius, duration } = this.options;
    const { engine, chunk } = ctx.appContext.services;
    const scene = engine?.getScene();
    if (!position || !scene || !chunk) return;

    const tiles = findGroundTiles(chunk, position, radius);
    if (tiles.length === 0) return;

    try {
      this.particles = this.createParticles(scene, () => randomGroundPoint(tiles, position, radius));
      this.particles.start();
    } catch (error) {
      logger.error('Failed to create ground flames', { error });
      this.stop();
      return;
    }

    await new Promise<void>((resolve) => {
      this.finish = resolve;
      // The last flames burn down within the duration
      this.timer = setTimeout(() => {
        this.particles?.stop();
        this.timer = setTimeout(() => this.stop(), MAX_LIFE * 1000);
      }, Math.max(0, duration - MAX_LIFE) * 1000);
    });
  }

  private createParticles(scene: Scene, findPlace: () => EffectPosition | undefined): ParticleSystem {
    const { position, radius, height = 1 } = this.options;
    const rate = Math.min(DENSITY * Math.PI * radius * radius, MAX_RATE);
    const particles = new ParticleSystem('groundFlames', Math.ceil(rate * MAX_LIFE), scene);
    particles.renderingGroupId = RENDERING_GROUPS.WORLD;
    particles.particleTexture = this.createTexture(scene);
    particles.emitter = new Vector3(position.x, position.y, position.z);
    particles.startPositionFunction = (_matrix, start) => {
      const place = findPlace() ?? position;
      start.set(place.x, place.y + 0.1, place.z);
    };
    particles.startDirectionFunction = (_matrix, direction) => {
      direction.set((Math.random() - 0.5) * 0.3, 1, (Math.random() - 0.5) * 0.3);
    };
    particles.emitRate = rate;
    particles.minLifeTime = MAX_LIFE / 2;
    particles.maxLifeTime = MAX_LIFE;
    particles.minEmitPower = height * 0.8;
    particles.maxEmitPower = height * 1.5;
    particles.updateSpeed = 1 / 60;
    particles.minSize = 0.25;
    particles.maxSize = 0.5;
    particles.addSizeGradient(0, 0.3, 0.5);
    particles.addSizeGradient(0.3, 0.35, 0.6);
    particles.addSizeGradient(1, 0.05);

    const core = Color3.FromHexString(this.options.coreColor ?? '#ffe08a');
    const color = Color3.FromHexString(this.options.color ?? '#ff5a1a');
    const dark = color.scale(0.4);
    particles.addColorGradient(0, new Color4(core.r, core.g, core.b, 0));
    particles.addColorGradient(0.15, new Color4(core.r, core.g, core.b, 0.85));
    particles.addColorGradient(0.5, new Color4(color.r, color.g, color.b, 0.75));
    particles.addColorGradient(1, new Color4(dark.r, dark.g, dark.b, 0));
    particles.blendMode = ParticleSystem.BLENDMODE_STANDARD;
    return particles;
  }

  /** Soft round spot, it gets its color from the particles */
  private createTexture(scene: Scene): RawTexture {
    const data = new Uint8Array(TEXTURE_SIZE * TEXTURE_SIZE * 4);
    const middle = (TEXTURE_SIZE - 1) / 2;
    for (let y = 0; y < TEXTURE_SIZE; y++) {
      for (let x = 0; x < TEXTURE_SIZE; x++) {
        const light = Math.max(0, 1 - Math.hypot(x - middle, y - middle) / middle);
        data.set([255, 255, 255, Math.round(255 * Math.min(1, light * 1.6))], (y * TEXTURE_SIZE + x) * 4);
      }
    }
    return RawTexture.CreateRGBATexture(
      data,
      TEXTURE_SIZE,
      TEXTURE_SIZE,
      scene,
      false,
      false,
      Constants.TEXTURE_BILINEAR_SAMPLINGMODE
    );
  }

  stop(): void {
    if (this.timer !== null) {
      clearTimeout(this.timer);
      this.timer = null;
    }
    this.particles?.dispose();
    this.particles = null;
    this.finish?.();
    this.finish = null;
  }
}
