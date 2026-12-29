/**
 * OceanRenderer - Renders ocean water surfaces
 *
 * Creates flat water surfaces on TOP of blocks using Babylon.js WaterMaterial.
 * All ocean blocks of a chunk at the same height share one mesh, equal surfaces share one material.
 *
 * Features:
 * - Flat horizontal water surface at block top
 * - Babylon.js WaterMaterial with waves and reflections
 * - Configurable via wind parameters (windForce, waveHeight, etc.)
 * - Supports offset, scaling transformations
 */

import { MeshBuilder, Color3 } from '@babylonjs/core';
import { getLogger, TextureHelper, Shape } from '@nimbus/shared';
import type { ClientBlock } from '../types';
import { BlockRenderer } from './BlockRenderer';
import type { RenderContext } from '../services/RenderService';
import { RENDERING_GROUPS } from '../config/renderingGroups';
import type { WaterMaterialPool } from './WaterMaterialPool';

const logger = getLogger('OceanRenderer');

/**
 * OceanRenderer - Renders flat ocean water surfaces
 *
 * Creates horizontal planes with WaterMaterial for realistic water animation.
 * Default size: 1x1 unit, positioned at TOP of block.
 */
export class OceanRenderer extends BlockRenderer {
  constructor(private readonly waterMaterials: WaterMaterialPool) {
    super();
  }

  /**
   * OceanRenderer needs separate mesh per block
   * (WaterMaterial needs separate mesh for reflections/refractions)
   */
  needsSeparateMesh(): boolean {
    return true;
  }

  /**
   * Render an OCEAN block
   *
   * Creates a flat horizontal water surface at the top of the block.
   * Uses WaterMaterial for animated waves.
   *
   * @param renderContext Render context
   * @param clientBlock Block to render
   */
  async render(renderContext: RenderContext, clientBlock: ClientBlock): Promise<void> {
    const block = clientBlock.block;
    const modifier = clientBlock.currentModifier;

    if (!modifier || !modifier.visibility) {
      logger.warn('OceanRenderer: No visibility modifier', { block });
      return;
    }

    // Validate shape
    const shape = modifier.visibility.shape ?? Shape.CUBE;
    if (shape !== Shape.OCEAN) {
      logger.warn('OceanRenderer: Not an OCEAN shape', { shape, block });
      return;
    }

    // Get textures
    const textures = modifier.visibility.textures;
    if (!textures || Object.keys(textures).length === 0) {
      logger.warn('OceanRenderer: No textures defined (need bump texture)', { block });
      return;
    }

    // Get bump texture (required for WaterMaterial)
    // Can be defined as TextureKey.ALL (0) or TextureKey.TOP (1)
    const bumpTexture = textures[0] || textures[1];
    if (!bumpTexture) {
      logger.warn('OceanRenderer: No bump texture defined', { block });
      return;
    }

    const bumpTextureDef = TextureHelper.normalizeTexture(bumpTexture);

    // Get water color from texture color field (default: blue)
    let waterColor = new Color3(0.1, 0.4, 0.8); // Blue
    if (bumpTextureDef.color) {
      waterColor = this.parseColor(bumpTextureDef.color);
    }

    // Block position
    const pos = block.position;

    // Get chunk coordinates from clientBlock
    const chunkX = clientBlock.chunk.cx;
    const chunkZ = clientBlock.chunk.cz;

    // Water surface Y position (TOP of block)
    const waterY = pos.y + 0.5;

    // Create ocean mesh
    await this.createOceanMesh(
      clientBlock,
      waterY,
      bumpTextureDef.path,
      waterColor,
      renderContext
    );
  }

  /**
   * Parse color from string
   *
   * Supports: "#FF6600", "rgb(255,102,0)", etc.
   * Fallback: Blue
   */
  private parseColor(colorString: string): Color3 {
    try {
      colorString = colorString.trim();

      // Hex format: "#0066CC"
      if (colorString.startsWith('#')) {
        const hex = colorString.substring(1);
        const r = parseInt(hex.substring(0, 2), 16) / 255;
        const g = parseInt(hex.substring(2, 4), 16) / 255;
        const b = parseInt(hex.substring(4, 6), 16) / 255;
        return new Color3(r, g, b);
      }

      // RGB format: "rgb(10,102,204)"
      if (colorString.startsWith('rgb')) {
        const match = colorString.match(/\d+/g);
        if (match && match.length >= 3) {
          const r = parseInt(match[0]) / 255;
          const g = parseInt(match[1]) / 255;
          const b = parseInt(match[2]) / 255;
          return new Color3(r, g, b);
        }
      }

      logger.warn('Could not parse color, using default blue', { colorString });
      return new Color3(0.1, 0.4, 0.8);
    } catch (error) {
      logger.warn('Error parsing color, using default blue', { colorString, error });
      return new Color3(0.1, 0.4, 0.8);
    }
  }

  /**
   * Create ocean mesh with WaterMaterial
   *
   * Uses shared mesh per Y-level within chunk for efficiency.
   * Multiple ocean blocks at same Y-level share one large water surface.
   * The mesh is automatically registered for disposal when chunk is unloaded.
   *
   * @param clientBlock Block to create ocean for
   * @param waterY Water surface Y position
   * @param bumpTexturePath Bump texture for water waves
   * @param waterColor Water color tint
   * @param renderContext Render context with resourcesToDispose
   */
  private async createOceanMesh(
    clientBlock: ClientBlock,
    waterY: number,
    bumpTexturePath: string,
    waterColor: Color3,
    renderContext: RenderContext
  ): Promise<void> {
    const block = clientBlock.block;
    const scene = renderContext.renderService.materialService.scene;

    // Get chunk size from world info
    const worldInfo = renderContext.renderService.appContext.worldInfo;
    const chunkSize = worldInfo?.chunkSize ?? 32; // fallback to 32 if worldInfo not available

    // Get chunk coordinates from clientBlock
    const chunkX = clientBlock.chunk.cx;
    const chunkZ = clientBlock.chunk.cz;

    // Create shared mesh name per Y-level WITHIN THIS CHUNK (all ocean blocks at same Y in same chunk share one mesh)
    const sharedMeshName = `ocean_${chunkX}_${chunkZ}_y${block.position.y}`;

    // Get or create shared ocean mesh for this Y-level
    const plane = renderContext.resourcesToDispose.getOrCreateMesh(
      sharedMeshName,
      () => {
        logger.debug('Creating shared ocean mesh', { name: sharedMeshName, chunkSize });

        // Calculate chunk center position in world coordinates
        const chunkCenterX = chunkX * chunkSize + chunkSize / 2;
        const chunkCenterZ = chunkZ * chunkSize + chunkSize / 2;

        // Create large flat ground with overlap for seamless chunk transitions
        // Slightly larger than chunk size with random offset = slight overlap that hides seams
        const randomOffsetX = (Math.random() - 0.5) * 0.3; // Random -0.15 to +0.15
        const randomOffsetZ = (Math.random() - 0.5) * 0.3;
        const randomSize = chunkSize + 0.5 + Math.random() * 1.0; // chunkSize + random 0.5 to 1.5

        const mesh = MeshBuilder.CreateGround(
          sharedMeshName,
          {
            width: randomSize, // Slightly larger with variation
            height: randomSize,
            subdivisions: 32, // More subdivisions = smoother waves
          },
          scene
        );

        // Position at chunk center with random offset (creates frayed/organic edges)
        mesh.position.set(
          chunkCenterX + randomOffsetX,
          waterY,
          chunkCenterZ + randomOffsetZ
        );

        // Set rendering group for world content
        mesh.renderingGroupId = RENDERING_GROUPS.WORLD;

        return mesh;
      }
    );

    if (!plane.material) {
      const lease = this.waterMaterials.acquire({
        y: waterY,
        bumpTexturePath,
        color: waterColor,
      });
      plane.material = lease.material;
      plane.isPickable = false;
      renderContext.resourcesToDispose.add(lease);
    }

    // Mesh is already tracked by getOrCreateMesh() - no extra add() needed

    logger.debug('Ocean block added to shared mesh', {
      sharedMeshName,
      position: `${block.position.x},${block.position.y},${block.position.z}`,
    });
  }
}
