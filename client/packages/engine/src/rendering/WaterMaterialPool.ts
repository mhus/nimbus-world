import { Color3, Vector2 } from '@babylonjs/core';
import type { AbstractMesh, IDisposable, RenderTargetTexture, Scene, Texture } from '@babylonjs/core';
import { WaterMaterial } from '@babylonjs/materials';
import { getLogger } from '@nimbus/shared';

const logger = getLogger('WaterMaterialPool');

/** Size of the reflection and refraction images; the waves blur them anyway */
const RENDER_TARGET_SIZE = 256;

/** Every n-th frame one of the images is drawn again */
const DEFAULT_REFRESH_INTERVAL = 2;

/** The images are never drawn on their own account, only when it is their turn */
const REFRESH_ON_DEMAND = Number.MAX_SAFE_INTEGER;

export interface WaterSurface {
  /** World height of the surface, the reflection plane */
  y: number;
  bumpTexturePath: string;
  color: Color3;
}

interface PoolEntry {
  material: WaterMaterial;
  users: number;
}

/** One use of a shared water material, to be disposed together with the water surface */
export interface WaterMaterialLease extends IDisposable {
  readonly material: WaterMaterial;
}

/**
 * Shares water materials between all surfaces that look the same.
 *
 * Every water material draws the world twice, for its reflection and its refraction. Surfaces
 * at the same height see the same reflection, so they need only one material together.
 * The images are drawn in turn, never two of them in the same frame.
 */
export class WaterMaterialPool {
  private readonly entries = new Map<string, PoolEntry>();
  private refreshInterval = DEFAULT_REFRESH_INTERVAL;
  private framesSinceRefresh = 0;
  private nextTarget = 0;

  /**
   * @param scene Scene of the materials
   * @param loadTexture Loads the (shared) bump texture
   * @param isReflected Selects the meshes that are visible in the water
   */
  constructor(
    private readonly scene: Scene,
    private readonly loadTexture: (path: string) => Promise<Texture | null>,
    private readonly isReflected: (mesh: AbstractMesh) => boolean
  ) {
    scene.onBeforeRenderObservable.add(() => this.refreshNextTarget());
  }

  acquire(surface: WaterSurface): WaterMaterialLease {
    const key = `${surface.y}|${surface.bumpTexturePath}|${surface.color.toHexString()}`;
    let entry = this.entries.get(key);
    if (!entry) {
      entry = { material: this.createMaterial(key, surface), users: 0 };
      this.entries.set(key, entry);
      void this.loadBumpTexture(key, entry, surface.bumpTexturePath);
    }
    entry.users++;

    const used = entry;
    let released = false;
    return {
      material: used.material,
      dispose: () => {
        if (released) return;
        released = true;
        this.release(key, used);
      },
    };
  }

  /**
   * Draw the reflections less often than usual
   *
   * @param factor 1 = usual rate, 4 = a quarter of it
   */
  setRefreshReduction(factor: number): void {
    this.refreshInterval = DEFAULT_REFRESH_INTERVAL * factor;
  }

  private refreshNextTarget(): void {
    if (this.entries.size === 0 || ++this.framesSinceRefresh < this.refreshInterval) return;
    this.framesSinceRefresh = 0;

    const targets = [...this.entries.values()].flatMap(({ material }) =>
      this.renderTargets(material)
    );
    if (targets.length === 0) return;
    this.nextTarget = (this.nextTarget + 1) % targets.length;
    targets[this.nextTarget].resetRefreshCounter();
  }

  private release(key: string, entry: PoolEntry): void {
    entry.users--;
    if (entry.users > 0) return;

    this.entries.delete(key);
    // The bump texture belongs to the texture cache, the material would dispose it
    entry.material.bumpTexture = null as unknown as Texture;
    entry.material.dispose(true);
  }

  private createMaterial(key: string, surface: WaterSurface): WaterMaterial {
    const material = new WaterMaterial(
      `water_${key}`,
      this.scene,
      new Vector2(RENDER_TARGET_SIZE, RENDER_TARGET_SIZE)
    );

    // Adjusted for voxel scale
    material.windForce = -5;
    material.waveHeight = 0.05;
    material.bumpHeight = 0.02;
    material.waveLength = 0.15;
    material.waterColor = surface.color;
    material.colorBlendFactor = 0.3;
    material.windDirection = new Vector2(1, 1);
    material.backFaceCulling = false;

    // A predicate instead of a fixed list: chunks come and go while the material lives
    for (const target of this.renderTargets(material)) {
      target.renderListPredicate = this.isReflected;
      target.refreshRate = REFRESH_ON_DEMAND;
    }
    return material;
  }

  private async loadBumpTexture(key: string, entry: PoolEntry, path: string): Promise<void> {
    try {
      const texture = await this.loadTexture(path);
      if (!texture) {
        logger.warn('Failed to load bump texture for water', { path });
      } else if (this.entries.get(key) === entry) {
        entry.material.bumpTexture = texture;
      }
    } catch (error) {
      logger.warn('Failed to load bump texture for water', { path, error });
    }
  }

  private renderTargets(material: WaterMaterial): RenderTargetTexture[] {
    const targets = material.getRenderTargetTextures?.();
    return targets ? targets.data.slice(0, targets.length) : [];
  }
}
