import { Color3, Mesh, StandardMaterial, Vector3, VertexBuffer, VertexData } from '@babylonjs/core';
import { getLogger } from '@nimbus/shared';
import { ScrawlEffectHandler } from '../ScrawlEffectHandler';
import type { ScrawlExecContext } from '../ScrawlExecContext';
import { RENDERING_GROUPS } from '../../config/renderingGroups';

const logger = getLogger('SlashEffect');

const SEGMENTS = 24;

/** Part of the arc that is visible behind the blade */
const TRAIL = 0.7;

export interface SlashOptions {
  /** Hand of the attacker */
  source: { x: number; y: number; z: number };
  /** Point the attacker strikes at, gives the direction */
  target: { x: number; y: number; z: number };
  /** Color (default: "#ffffff") */
  color?: string;
  /** Distance of the edge to the hand in blocks (default: 1.6) */
  reach?: number;
  /** Width of the trail in blocks (default: 0.5) */
  width?: number;
  /** Angle of the arc in degrees (default: 130) */
  arc?: number;
  /** Tilt of the arc in degrees, 0 is level, 90 from top to bottom (default: 30) */
  tilt?: number;
  /** Duration in seconds (default: 0.3) */
  duration?: number;
}

/**
 * SlashEffect - trail of a blade in front of the attacker, the end of the effect is the end of the strike
 *
 * ```json
 * {
 *   "kind": "Play",
 *   "effectId": "slash",
 *   "ctx": { "source": "$sourcePos", "target": "$targetPos", "color": "#ffffff", "tilt": 30 }
 * }
 * ```
 */
export class SlashEffect extends ScrawlEffectHandler<SlashOptions> {
  private mesh: Mesh | null = null;
  private material: StandardMaterial | null = null;
  private animationHandle: number | null = null;
  private onEnd: (() => void) | null = null;

  async execute(ctx: ScrawlExecContext): Promise<void> {
    const scene = ctx.appContext.services.engine?.getScene();
    const { source, target } = this.options;
    if (!scene || !source || !target) {
      logger.warn('Scene, source or target not available');
      return;
    }

    this.mesh = new Mesh('slash', scene);
    this.mesh.renderingGroupId = RENDERING_GROUPS.WORLD;
    this.mesh.isPickable = false;
    this.createArc(this.mesh);

    this.material = new StandardMaterial('slashMaterial', scene);
    this.material.emissiveColor = Color3.FromHexString(this.options.color ?? '#ffffff');
    this.material.disableLighting = true;
    this.material.backFaceCulling = false;
    this.mesh.material = this.material;

    const startTime = this.now();
    const duration = this.options.duration ?? 0.3;
    const end = new Promise<void>((resolve) => {
      this.onEnd = resolve;
    });
    const animate = () => {
      const progress = (this.now() - startTime) / duration;
      if (progress >= 1) {
        this.stop();
        return;
      }
      this.updateTrail(progress);
      this.animationHandle = requestAnimationFrame(animate);
    };
    animate();
    await end;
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
    this.onEnd?.();
    this.onEnd = null;
  }

  /** Flat arc around the hand, from the right to the left side of the attacker */
  private createArc(mesh: Mesh): void {
    const { source, target } = this.options;
    const outer = this.options.reach ?? 1.6;
    const inner = Math.max(outer - (this.options.width ?? 0.5), 0);
    const arc = ((this.options.arc ?? 130) * Math.PI) / 180;
    const tilt = ((this.options.tilt ?? 30) * Math.PI) / 180;

    const forward = new Vector3(target.x - source.x, target.y - source.y, target.z - source.z);
    if (forward.length() < 0.01) {
      forward.set(0, 0, 1);
    }
    forward.normalize();
    const right = Vector3.Cross(Vector3.Up(), forward);
    if (right.length() < 0.01) {
      right.set(1, 0, 0);
    }
    right.normalize();
    const up = Vector3.Cross(forward, right);
    const side = right.scale(Math.cos(tilt)).add(up.scale(Math.sin(tilt)));

    const positions: number[] = [];
    const indices: number[] = [];
    for (let i = 0; i <= SEGMENTS; i++) {
      const angle = (0.5 - i / SEGMENTS) * arc;
      const direction = forward.scale(Math.cos(angle)).add(side.scale(Math.sin(angle)));
      // The trail gets narrow at both ends
      const width = (outer - inner) * Math.sin((Math.PI * (i + 1)) / (SEGMENTS + 2));
      for (const radius of [outer - width, outer]) {
        positions.push(
          source.x + direction.x * radius,
          source.y + direction.y * radius,
          source.z + direction.z * radius
        );
      }
      if (i < SEGMENTS) {
        const first = i * 2;
        indices.push(first, first + 1, first + 2, first + 1, first + 3, first + 2);
      }
    }

    const vertexData = new VertexData();
    vertexData.positions = positions;
    vertexData.indices = indices;
    vertexData.colors = new Array((SEGMENTS + 1) * 2 * 4).fill(0);
    vertexData.applyToMesh(mesh, true);
    mesh.hasVertexAlpha = true;
  }

  private updateTrail(progress: number): void {
    const colors: number[] = [];
    // The blade is through after 60 percent, then the trail fades
    const blade = Math.min(progress / 0.6, 1);
    const fade = progress > 0.6 ? 1 - (progress - 0.6) / 0.4 : 1;
    for (let i = 0; i <= SEGMENTS; i++) {
      const behind = blade - i / SEGMENTS;
      const alpha = behind < 0 ? 0 : Math.max(0, 1 - behind / TRAIL) * fade;
      colors.push(1, 1, 1, alpha * 0.2, 1, 1, 1, alpha);
    }
    this.mesh?.updateVerticesData(VertexBuffer.ColorKind, colors);
  }
}
