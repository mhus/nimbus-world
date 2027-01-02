/**
 * GroundWarningEffect - announces a strike on an area of the ground
 *
 * The edge shows the whole area from the beginning, so everybody sees where to go. The inside fills up until the
 * strike, so everybody sees how much time is left. The effect ends with the strike, the next step of a sequence
 * is the strike itself. With pulse it shows an area that strikes again and again.
 */

import { getLogger } from '@nimbus/shared';
import { Color3, Material, Mesh, ShaderMaterial, VertexData, type Scene } from '@babylonjs/core';
import { RENDERING_GROUPS } from '../../config/renderingGroups';
import type { AppContext } from '../../AppContext';
import type { EffectPosition } from '../EffectPositions';
import { findGroundTiles, type GroundTile } from '../GroundArea';
import { ScrawlEffectHandler } from '../ScrawlEffectHandler';
import type { ScrawlExecContext } from '../ScrawlExecContext';
import groundWarningVertexShader from './shaders/groundWarning.vertex.glsl?raw';
import groundWarningFragmentShader from './shaders/groundWarning.fragment.glsl?raw';

const logger = getLogger('GroundWarningEffect');

/** Distance to the ground, against flickering */
const LIFT = 0.04;

const DEFAULT_ALPHA = 0.85;

/** Share of the light that is left right before the next strike */
const DIMMED = 0.45;

/** Width of the edge in blocks */
const EDGE_WIDTH = 0.25;

export interface GroundWarningOptions {
  /** Center of the area on the ground */
  position: EffectPosition;

  /** Radius in blocks, take area_radius of the item */
  radius: number;

  /** Seconds until the strike, take area_delay of the item. With pulse: seconds the area lasts, area_duration */
  duration: number;

  /** Color as hex string, default #ff3300 */
  color?: string;

  /** Alpha/transparency (0-1, default 0.85) */
  alpha?: number;

  /**
   * Seconds between two strikes, take area_interval of the item. Then the effect shows an area that lasts: it is
   * filled all the time and lights up with every strike.
   */
  pulse?: number;
}

/**
 * Usage:
 * ```json
 * {
 *   "kind": "Play",
 *   "effectId": "groundWarning",
 *   "ctx": { "position": "$place", "radius": 3, "duration": 2, "color": "#ff3300" }
 * }
 * ```
 */
export class GroundWarningEffect extends ScrawlEffectHandler<GroundWarningOptions> {
  private mesh: Mesh | null = null;
  private material: ShaderMaterial | null = null;
  private animationHandle: number | null = null;
  private startTime = 0;
  private finish: (() => void) | null = null;

  async execute(ctx: ScrawlExecContext): Promise<void> {
    const { position } = this.options;
    if (!position) {
      logger.warn('No position available for ground warning');
      return;
    }

    try {
      this.show(ctx.appContext, position);
    } catch (error) {
      // The strike comes anyway, keep the time
      logger.error('Failed to create ground warning', { error });
    }

    this.startTime = this.now();
    await new Promise<void>((resolve) => {
      this.finish = resolve;
      this.animate();
    });
  }

  private show(appContext: AppContext, position: EffectPosition): void {
    const scene = appContext.services.engine?.getScene();
    const chunks = appContext.services.chunk;
    if (!scene || !chunks) return;

    const tiles = findGroundTiles(chunks, position, this.options.radius);
    if (tiles.length === 0) return;

    this.mesh = this.createMesh(scene, tiles, position);
    this.material = this.createMaterial(scene);
    this.mesh.material = this.material;
  }

  /** One quad per tile. The coordinates are relative to the center, so they stay precise far away from the origin. */
  private createMesh(scene: Scene, tiles: GroundTile[], center: EffectPosition): Mesh {
    const { radius } = this.options;
    const positions: number[] = [];
    const uvs: number[] = [];
    const indices: number[] = [];
    for (const { x, z, heights } of tiles) {
      const first = positions.length / 3;
      const corners = [
        [x, z],
        [x + 1, z],
        [x + 1, z + 1],
        [x, z + 1],
      ];
      corners.forEach(([cornerX, cornerZ], i) => {
        positions.push(cornerX - center.x, heights[i] - center.y + LIFT, cornerZ - center.z);
        uvs.push((cornerX - center.x) / radius, (cornerZ - center.z) / radius);
      });
      indices.push(first, first + 1, first + 2, first, first + 2, first + 3);
    }

    const data = new VertexData();
    data.positions = positions;
    data.uvs = uvs;
    data.indices = indices;

    const mesh = new Mesh('groundWarning', scene);
    data.applyToMesh(mesh);
    mesh.position.set(center.x, center.y, center.z);
    mesh.renderingGroupId = RENDERING_GROUPS.WORLD;
    mesh.isPickable = false;
    return mesh;
  }

  private createMaterial(scene: Scene): ShaderMaterial {
    const material = new ShaderMaterial(
      'groundWarningMaterial',
      scene,
      { vertexSource: groundWarningVertexShader, fragmentSource: groundWarningFragmentShader },
      {
        attributes: ['position', 'uv'],
        uniforms: ['worldViewProjection', 'color', 'alpha', 'progress', 'edge'],
      }
    );
    material.setColor3('color', Color3.FromHexString(this.options.color ?? '#ff3300'));
    material.setFloat('alpha', this.options.alpha ?? DEFAULT_ALPHA);
    material.setFloat('progress', 0);
    material.setFloat('edge', Math.min(EDGE_WIDTH / this.options.radius, 0.5));
    material.backFaceCulling = false;
    material.transparencyMode = Material.MATERIAL_ALPHABLEND;
    material.needAlphaBlending = () => true;
    material.disableDepthWrite = true;
    return material;
  }

  private animate = () => {
    const seconds = this.now() - this.startTime;
    const progress = seconds / Math.max(this.options.duration, 0.01);
    if (progress >= 1) {
      this.stop();
      return;
    }
    this.showProgress(seconds, progress);
    this.animationHandle = requestAnimationFrame(this.animate);
  };

  private showProgress(seconds: number, progress: number): void {
    const pulse = this.options.pulse ?? 0;
    if (pulse <= 0) {
      this.material?.setFloat('progress', progress);
      return;
    }
    const sinceStrike = (seconds % pulse) / pulse;
    this.material?.setFloat('progress', 1);
    this.material?.setFloat('alpha', (this.options.alpha ?? DEFAULT_ALPHA) * (1 - (1 - DIMMED) * sinceStrike));
  }

  stop(): void {
    if (this.animationHandle !== null) {
      cancelAnimationFrame(this.animationHandle);
      this.animationHandle = null;
    }
    this.mesh?.dispose();
    this.mesh = null;
    this.material?.dispose();
    this.material = null;
    this.finish?.();
    this.finish = null;
  }
}
