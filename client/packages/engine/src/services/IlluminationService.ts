import { GlowLayer } from '@babylonjs/core';
import { getLogger } from '@nimbus/shared';
import type { Color4, Material, Mesh, Scene, StandardMaterial } from '@babylonjs/core';
import type { AppContext } from '../AppContext';
import { RENDERING_GROUPS } from '../config/renderingGroups';

const logger = getLogger('IlluminationService');

/**
 * IlluminationService - Manages block illumination and glow effects
 *
 * Features:
 * - Creates and manages scene-wide GlowLayer
 * - Tracks meshes with illumination modifiers
 * - Applies selective glow to illuminated blocks
 * - The rest of the world is drawn black into the glow map, so walls hide the glow behind them
 */
export class IlluminationService {
  private scene: Scene;
  private appContext: AppContext;
  private glowLayer?: GlowLayer;

  // Track illuminated meshes for cleanup
  private illuminatedMeshes: Set<Mesh> = new Set();

  constructor(scene: Scene, appContext: AppContext) {
    this.scene = scene;
    this.appContext = appContext;

    this.initialize();
  }

  /**
   * Initialize GlowLayer for scene
   */
  private initialize(): void {
    // Create GlowLayer with optimized settings
    this.glowLayer = new GlowLayer('illuminationGlow', this.scene, {
      mainTextureRatio: 0.5, // Half resolution for performance
      blurKernelSize: 32, // Glow spread amount
      renderingGroupId: RENDERING_GROUPS.WORLD, // Sky, sun and overlays neither glow nor hide
    });

    // No included-only meshes: they would remove everything else from the glow map,
    // also what is in front of the light
    this.glowLayer.customEmissiveColorSelector = (mesh, _subMesh, material, result) =>
      this.selectGlowColor(mesh as Mesh, material, result);

    // Nothing to draw until the first mesh is registered
    this.glowLayer.isEnabled = false;

    // Configure glow intensity
    this.glowLayer.intensity = 1.0;

    logger.info('IlluminationService initialized with GlowLayer');
  }

  private selectGlowColor(mesh: Mesh, material: Material, result: Color4): void {
    const { emissiveColor, emissiveTexture } = material as StandardMaterial;
    if (this.illuminatedMeshes.has(mesh) && emissiveColor) {
      const level = emissiveTexture?.level ?? 1;
      result.set(
        emissiveColor.r * level,
        emissiveColor.g * level,
        emissiveColor.b * level,
        material.alpha
      );
      return;
    }
    // Black hides the glow behind it, transparent things like glass and water let it through
    result.set(0, 0, 0, material.needAlphaBlendingForMesh(mesh) ? 0 : 1);
  }

  /**
   * Register a mesh for illumination glow effect
   *
   * @param mesh Mesh to apply glow to
   * @param color Glow color (hex string)
   * @param intensity Glow intensity (0-1)
   */
  registerMesh(mesh: Mesh, color: string, intensity: number = 1.0): void {
    if (!this.glowLayer || this.illuminatedMeshes.has(mesh)) return;

    this.illuminatedMeshes.add(mesh);
    mesh.onDisposeObservable.addOnce(() => this.unregisterMesh(mesh));
    this.glowLayer.isEnabled = true;

    logger.info('Mesh registered for illumination', {
      meshName: mesh.name,
      color,
      intensity,
    });
  }

  /**
   * Unregister a mesh from illumination
   */
  unregisterMesh(mesh: Mesh): void {
    if (!this.glowLayer) return;

    this.illuminatedMeshes.delete(mesh);
    this.glowLayer.isEnabled = this.illuminatedMeshes.size > 0;
  }

  /**
   * Dispose all resources
   */
  dispose(): void {
    logger.info('Disposing IlluminationService', {
      illuminatedMeshCount: this.illuminatedMeshes.size,
    });

    this.illuminatedMeshes.clear();

    if (this.glowLayer) {
      this.glowLayer.dispose();
      this.glowLayer = undefined;
    }
  }
}
