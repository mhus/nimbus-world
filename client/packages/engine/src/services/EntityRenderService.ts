/**
 * EntityRenderService - Renders entities in the world
 *
 * Manages entity visualization:
 * - Loads entity models via ModelService
 * - Creates and updates entity meshes
 * - Handles entity animations and poses
 * - Responds to EntityService events (appear, disappear, transform, pose changes)
 */

import { Mesh, Scene, Vector3, AnimationGroup } from '@babylonjs/core';
import type { PBRMaterial } from '@babylonjs/core';
import { getLogger, ExceptionHandler, type ClientEntity, type EntityPathway } from '@nimbus/shared';
import type { AppContext } from '../AppContext';
import type { EntityService } from './EntityService';
import type { ModelService } from './ModelService';
import { RENDERING_GROUPS } from '../config/renderingGroups';
import { EntityLabelRenderer } from '../rendering/EntityLabelRenderer';
import { SpeechBubbleRenderer } from '../rendering/SpeechBubbleRenderer';
import { ModelModifierService } from './ModelModifierService';

const logger = getLogger('EntityRenderService');

/**
 * Rendered entity data
 */
interface RenderedEntity {
  /** Entity ID */
  id: string;

  /** Root mesh (rotationNode - controls position/rotation) */
  mesh: Mesh;

  /** Model root node (child of mesh, may be affected by animations) */
  modelRoot?: any;

  /** Pathway lines (for debugging) */
  pathwayLines?: any;

  /** Animation groups (if any) */
  animations?: AnimationGroup[];

  /** Current animation group playing */
  currentAnimation?: AnimationGroup;

  /** Speed of the current animation at one block per second */
  currentSpeedMultiplier?: number;

  /** Current pose ID (to detect changes) */
  currentPose?: number;

  /** Cloned materials from model modifiers (for disposal) */
  clonedMaterials?: PBRMaterial[];
}

/**
 * EntityRenderService - Manages entity rendering
 *
 * Features:
 * - Listens to EntityService events
 * - Loads models via ModelService
 * - Creates and updates entity meshes
 * - Handles animations and poses
 * - Automatic cleanup when entities disappear
 */
export class EntityRenderService {
  private scene: Scene;
  private appContext: AppContext;
  private entityService: EntityService;
  private modelService: ModelService;

  // Rendered entities: entityId -> RenderedEntity
  private renderedEntities: Map<string, RenderedEntity> = new Map();

  // Entity label renderer
  private entityLabelRenderer: EntityLabelRenderer;

  private speechBubbleRenderer: SpeechBubbleRenderer;

  // Debug: Show pathway lines
  private _showPathways: boolean = false;

  // Track warned missing poses to avoid spam (entityId:pose -> true)
  private warnedMissingPoses: Set<string> = new Set();

  // Track entities currently being created to prevent duplicate mesh creation
  private entitiesBeingCreated: Set<string> = new Set();

  constructor(scene: Scene, appContext: AppContext, entityService: EntityService, modelService: ModelService) {
    this.scene = scene;
    this.appContext = appContext;
    this.entityService = entityService;
    this.modelService = modelService;

    // Initialize label renderer
    this.entityLabelRenderer = new EntityLabelRenderer(scene);
    this.speechBubbleRenderer = new SpeechBubbleRenderer(scene);

    logger.debug('EntityRenderService initialized');

    // Register event listeners
    this.registerEventListeners();
  }

  /**
   * Register event listeners on EntityService
   */
  private registerEventListeners(): void {
    // Listen for pathway updates (entity appears or moves)
    this.entityService.on('pathway', async (pathway: EntityPathway) => {
      await this.onEntityPathway(pathway);

      // Create label when entity appears (skip for player avatar in ego mode)
      if (!this.isPlayerAvatarInEgoMode(pathway.entityId)) {
        const clientEntity = await this.entityService.getEntity(pathway.entityId);
        if (clientEntity) {
          this.entityLabelRenderer.createLabel(clientEntity);
        }
      }
    });

    // Listen for transform updates (position/rotation/pose changes)
    this.entityService.on('transform', async (data: any) => {
      this.updateEntityTransform(data.entityId, data.position, data.rotation);
      if (data.pose !== undefined) {
        this.updateEntityPose(data.entityId, data.pose, data.velocity);
      }

      // Update label (skip for player avatar in ego mode)
      if (!this.isPlayerAvatarInEgoMode(data.entityId)) {
        const clientEntity = await this.entityService.getEntity(data.entityId);
        if (clientEntity) {
          this.entityLabelRenderer.updateLabel(clientEntity);
        }
      }
    });

    // Listen for entity visibility changes
    this.entityService.on('visibility', (data: { entityId: string; visible: boolean }) => {
      this.onEntityVisibility(data.entityId, data.visible);

      // Update label visibility
      this.entityLabelRenderer.setLabelVisibility(data.entityId, data.visible);
    });

    // Listen for entity removal
    this.entityService.on('removed', (entityId: string) => {
      this.onEntityRemoved(entityId);

      // Remove label
      this.entityLabelRenderer.removeLabel(entityId);
      this.speechBubbleRenderer.remove(entityId);
    });

    this.entityService.on('say', (data: { clientEntity: ClientEntity; text: string; seconds: number }) => {
      this.speechBubbleRenderer.show(data.clientEntity, data.text, data.seconds);
    });

    logger.debug('Event listeners registered');
  }

  /**
   * Handle entity pathway update (entity appears or moves)
   */
  /**
   * Update entity pathway (creates entity if it doesn't exist)
   * @param pathway Entity pathway
   */
  async updateEntityPathway(pathway: EntityPathway): Promise<void> {
    try {
      const entityId = pathway.entityId;

      logger.debug('Pathway event received', { entityId, waypointCount: pathway.waypoints.length });

      // Check if entity is already rendered
      if (this.renderedEntities.has(entityId)) {
        // Entity already exists, update pathway lines if enabled
        if (this._showPathways) {
          logger.debug('Entity pathway updated, redrawing lines', { entityId });
          await this.drawPathwayLines(entityId, pathway);
        }
        return;
      }

      // Check if entity is currently being created (prevent duplicate mesh from race condition)
      if (this.entitiesBeingCreated.has(entityId)) {
        logger.debug('Entity creation already in progress, skipping', { entityId });
        return;
      }

      // Entity doesn't exist yet, create it
      logger.debug('Creating new entity', { entityId });
      this.entitiesBeingCreated.add(entityId);
      try {
        await this.createEntity(entityId);
      } finally {
        this.entitiesBeingCreated.delete(entityId);
      }

      // Draw pathway lines if enabled
      if (this._showPathways) {
        await this.drawPathwayLines(entityId, pathway);
      }
    } catch (error) {
      ExceptionHandler.handle(error, 'EntityRenderService.updateEntityPathway', {
        entityId: pathway.entityId,
      });
    }
  }

  /**
   * Handle entity pathway events (private event handler)
   */
  private async onEntityPathway(pathway: EntityPathway): Promise<void> {
    await this.updateEntityPathway(pathway);
  }

  /**
   * Handle entity visibility change
   */
  /**
   * Set entity visibility
   * @param entityId Entity ID
   * @param visible Whether entity should be visible
   */
  setEntityVisibility(entityId: string, visible: boolean): void {
    try {
      const rendered = this.renderedEntities.get(entityId);
      if (!rendered || rendered.mesh.isEnabled(false) === visible) {
        return;
      }

      rendered.mesh.setEnabled(visible);
      logger.debug('Entity visibility changed', { entityId, visible });
    } catch (error) {
      ExceptionHandler.handle(error, 'EntityRenderService.setEntityVisibility', { entityId, visible });
    }
  }

  /**
   * Handle entity visibility events (private event handler)
   */
  private onEntityVisibility(entityId: string, visible: boolean): void {
    this.setEntityVisibility(entityId, visible);
  }

  /**
   * Handle entity removal
   */
  private onEntityRemoved(entityId: string): void {
    try {
      this.removeEntity(entityId);
    } catch (error) {
      ExceptionHandler.handle(error, 'EntityRenderService.onEntityRemoved', { entityId });
    }
  }

  /**
   * Create and render entity
   */
  private async createEntity(entityId: string): Promise<void> {
    try {
      // Get entity from EntityService
      const clientEntity = await this.entityService.getEntity(entityId);
      if (!clientEntity) {
        logger.warn('Entity not found in EntityService', { entityId });
        return;
      }

      // Load GLB container via ModelService
      const modelPath = clientEntity.model.modelPath;
      const container = await this.modelService.loadGlbContainer(modelPath);
      if (!container) {
        logger.error('Failed to load entity model container', { entityId, modelPath });
        return;
      }

      // Instantiate model for this entity (clones mesh + skeleton + animations)
      const result = container.instantiateModelsToScene(
        name => `entity_${entityId}_${name}`,
        false, // Don't clone materials
        { doNotInstantiate: false }
      );

      if (!result.rootNodes || result.rootNodes.length === 0) {
        logger.error('No root nodes in instantiated model', { entityId, modelPath });
        return;
      }

      // Get root node (might be TransformNode, not Mesh)
      const modelRootNode = result.rootNodes[0];
      modelRootNode.setEnabled(true);

      // Set rendering group for all meshes in the entity model
      modelRootNode.getChildMeshes().forEach(mesh => {
        // Skip instanced meshes (they inherit from source mesh)
        if (!mesh.isAnInstance) {
          mesh.renderingGroupId = RENDERING_GROUPS.WORLD;
        }
      });

      // Store entity ID in metadata for selection/raycasting
      modelRootNode.metadata = modelRootNode.metadata || {};
      modelRootNode.metadata.entityId = entityId;

      // Create a parent TransformNode for manual rotation control
      // This prevents animations from overwriting our rotation
      const { TransformNode } = await import('@babylonjs/core');
      const rotationNode = new TransformNode(`entity_rotation_${entityId}`, this.scene);
      rotationNode.metadata = { entityId }; // Also store in rotation node
      modelRootNode.parent = rotationNode;

      // Enable shadows for entity meshes
      const envService = this.appContext.services.environment;
      if (envService && envService.getShadowGenerator) {
        const shadowGenerator = envService.getShadowGenerator();
        if (shadowGenerator) {
          const shadowMap = shadowGenerator.getShadowMap();
          if (shadowMap && shadowMap.renderList) {
            // Get all child meshes and enable shadows
            const childMeshes = modelRootNode.getChildMeshes();
            for (const mesh of childMeshes) {
              // Skip instanced meshes - they inherit receiveShadows from source mesh
              if (!mesh.isAnInstance) {
                mesh.receiveShadows = true;
              }
              // Add to renderList directly (like chunks)
              shadowMap.renderList.push(mesh);
            }
            if (childMeshes.length > 0) {
              logger.debug('Entity meshes registered for shadows (casting + receiving)', {
                entityId,
                meshCount: childMeshes.length,
              });
            }
          }
        }
      }

      // Get cloned animation groups (automatically retargeted to this instance)
      const animations = result.animationGroups || [];

      logger.debug('Entity model instantiated', {
        entityId,
        modelPath,
        animationCount: animations.length,
      });

      // Apply model modifiers (bone scale, material color)
      const modifierService = new ModelModifierService();
      const modifierResult = modifierService.applyModifiers(
        entityId,
        result,
        clientEntity.model.modelModifierMapping,
        clientEntity.entity.modelModifier
      );

      // Apply initial transform to rotation node
      const pos = clientEntity.currentPosition;
      const rot = clientEntity.currentRotation;

      // Apply position with offset from model
      const offset = clientEntity.model.positionOffset;
      rotationNode.position = new Vector3(
        pos.x + offset.x,
        pos.y + offset.y,
        pos.z + offset.z
      );

      // Apply rotation with offset from model
      rotationNode.rotation.y = (rot.y * Math.PI) / 180;
      const rotOffset = clientEntity.model.rotationOffset;
      rotationNode.rotation.y += (rotOffset.y * Math.PI) / 180;
      if ('p' in rotOffset) {
        rotationNode.rotation.x += ((rotOffset as any).p * Math.PI) / 180;
      }

      // Apply scale from model
      const scale = clientEntity.model.scale;
      rotationNode.scaling = new Vector3(scale.x, scale.y, scale.z);

      // Store rendered entity (use rotationNode as mesh for transform updates)
      const rendered: RenderedEntity = {
        id: entityId,
        mesh: rotationNode as any, // Store rotation node (controls position/rotation)
        modelRoot: modelRootNode, // Store model root to reset animation bleed-through
        animations: animations.length > 0 ? animations : undefined,
        clonedMaterials: modifierResult.clonedMaterials.length > 0 ? modifierResult.clonedMaterials : undefined,
      };

      this.renderedEntities.set(entityId, rendered);

      // Start initial animation based on current pose
      if (animations.length > 0) {
        this.updateEntityPose(entityId, clientEntity.currentPose);
      }

      // Store mesh reference in ClientEntity for EntityService
      clientEntity.meshes = [modelRootNode as any];

      // Make all meshes pickable for entity selection (raycasting)
      if (result.rootNodes) {
        for (const node of result.rootNodes) {
          // Set isPickable on all mesh children recursively
          node.getChildMeshes().forEach((mesh) => {
            mesh.isPickable = true;
            // Also store entityId in child mesh metadata for selection
            mesh.metadata = mesh.metadata || {};
            mesh.metadata.entityId = entityId;
          });
          // Also set on root if it's a mesh
          if ('isPickable' in node) {
            (node as any).isPickable = true;
          }
        }
      }

      // Check initial visibility - entity may be out of range or in unloaded chunk
      if (!clientEntity.visible) {
        rotationNode.setEnabled(false);
        logger.debug('Entity created but hidden (not visible)', { entityId });
      } else {
        logger.debug('Entity created and rendered', { entityId, modelPath });
      }
    } catch (error) {
      throw ExceptionHandler.handleAndRethrow(error, 'EntityRenderService.createEntity', { entityId });
    }
  }

  /**
   * Remove entity from scene
   */
  removeEntity(entityId: string): void {
    const rendered = this.renderedEntities.get(entityId);
    if (!rendered) {
      return;
    }

    // Stop animations
    if (rendered.currentAnimation) {
      rendered.currentAnimation.stop();
    }

    // Dispose animations
    if (rendered.animations) {
      for (const anim of rendered.animations) {
        anim.dispose();
      }
    }

    // Dispose cloned materials from model modifiers
    if (rendered.clonedMaterials) {
      for (const mat of rendered.clonedMaterials) {
        mat.dispose();
      }
    }

    // Dispose pathway lines
    if (rendered.pathwayLines) {
      rendered.pathwayLines.dispose();
    }

    // Dispose mesh
    rendered.mesh.dispose();

    this.renderedEntities.delete(entityId);
    logger.debug('Entity removed', { entityId });
  }

  /**
   * Update entity transform (called by EntityService or interpolation)
   */
  updateEntityTransform(
    entityId: string,
    position: { x: number; y: number; z: number },
    rotation: { y: number; p?: number }
  ): void {
    const rendered = this.renderedEntities.get(entityId);
    if (!rendered) {
      return;
    }

    // Get entity to check offsets
    const clientEntity = this.entityService.getCachedEntity(entityId);
    if (!clientEntity) {
      return;
    }

    // Update position with offset from model
    const offset = clientEntity.model.positionOffset;
    rendered.mesh.position.set(
      position.x + offset.x,
      position.y + offset.y,
      position.z + offset.z
    );

    // Update rotation with offset from model
    if ('rotation' in rendered.mesh) {
      const rotOffset = clientEntity.model.rotationOffset;
      (rendered.mesh as any).rotation.y = (rotation.y * Math.PI) / 180 + (rotOffset.y * Math.PI) / 180;
      if (rotation.p !== undefined) {
        const rotOffsetP = ('p' in rotOffset) ? (rotOffset as any).p : 0;
        (rendered.mesh as any).rotation.x = (rotation.p * Math.PI) / 180 + (rotOffsetP * Math.PI) / 180;
      }
    }

    // Reset model root rotation.z to prevent animation bleed-through
    // Animations (e.g., walk cycle) can set rotation.z on the model root node,
    // and AnimationGroup.stop() does not reset values. This causes sideways tilt.
    if (rendered.modelRoot && 'rotation' in rendered.modelRoot) {
      rendered.modelRoot.rotation.z = 0;
    }
  }

  /**
   * Update entity pose/animation
   */
  updateEntityPose(entityId: string, pose: number, velocity?: number): void {
    const rendered = this.renderedEntities.get(entityId);
    if (!rendered || !rendered.animations) {
      return;
    }

    // if (entityId === '@player_avatar') {
    //   logger.debug('updateEntityPose', entityId, pose, rendered.currentPose, velocity);
    // }
    // Check if pose actually changed
    if (rendered.currentPose === pose) {
      // Don't restart the animation, only adjust it if the entity gets faster or slower
      if (rendered.currentAnimation && rendered.currentSpeedMultiplier !== undefined) {
        const speedRatio = this.getSpeedRatio(rendered.currentSpeedMultiplier, rendered.currentAnimation.loopAnimation, velocity);
        if (rendered.currentAnimation.speedRatio !== speedRatio) {
          rendered.currentAnimation.speedRatio = speedRatio;
        }
      }
      return;
    }

    // Get entity to check pose mapping
    const clientEntity = this.entityService.getCachedEntity(entityId);
    if (!clientEntity) {
      return;
    }

    // Get animation config from pose mapping
    const poseConfig = clientEntity.model.poseMapping.get(pose);
    if (!poseConfig) {
      // Only warn once per entityId:pose combination to avoid spam
      const warnKey = `${entityId}:${pose}`;
      if (!this.warnedMissingPoses.has(warnKey)) {
        const modelId = clientEntity.model.name;
        logger.warn('No animation config found for pose', { entityId, pose, modelId });
        this.warnedMissingPoses.add(warnKey);
      }
      return;
    }

    const animation = this.findAnimation(rendered, poseConfig.animationName);
    if (!animation) {
      logger.warn('Animation not found', {
        entityId,
        animationName: poseConfig.animationName,
        searchedFor: [poseConfig.animationName, `entity_${entityId}_${poseConfig.animationName}`],
        availableAnimations: rendered.animations.map(a => a.name),
      });
      return;
    }

    // Stop current animation of THIS entity (not all animations in scene!)
    if (rendered.currentAnimation) {
      rendered.currentAnimation.stop();
    }

    // Play new animation
    animation.start(poseConfig.loop, this.getSpeedRatio(poseConfig.speedMultiplier, poseConfig.loop, velocity));
    rendered.currentAnimation = animation;
    rendered.currentSpeedMultiplier = poseConfig.speedMultiplier;
    rendered.currentPose = pose; // Remember current pose

    logger.debug('Entity animation changed', { entityId, pose, animationName: poseConfig.animationName });
  }

  /** Instantiated animations have the entity as prefix */
  private findAnimation(rendered: RenderedEntity, animationName: string): AnimationGroup | undefined {
    return rendered.animations?.find(a => a.name === animationName || a.name === `entity_${rendered.id}_${animationName}`);
  }

  /**
   * Play the animation of a pose from its beginning the next time the entity gets this pose, even if it has it already.
   *
   * @returns duration of the animation in milliseconds, undefined if the entity does not have it
   */
  restartPose(entityId: string, pose: number): number | undefined {
    const rendered = this.renderedEntities.get(entityId);
    const poseConfig = this.entityService.getCachedEntity(entityId)?.model.poseMapping.get(pose);
    const animation = rendered && poseConfig && this.findAnimation(rendered, poseConfig.animationName);
    if (!animation) return undefined;
    if (rendered.currentPose === pose) rendered.currentPose = undefined;
    return (animation.getLength() * 1000) / (poseConfig.speedMultiplier || 1);
  }

  /** Walking and running is played faster the faster the entity moves, a strike or a jump is not */
  private getSpeedRatio(speedMultiplier: number, loop: boolean, velocity?: number): number {
    return loop && velocity !== undefined && velocity > 0 ? speedMultiplier * velocity : speedMultiplier;
  }

  /**
   * Check if entity is the player's own avatar and camera is in ego (first-person) mode.
   * In ego mode, the player's label should not be shown because the camera doesn't track it.
   */
  private isPlayerAvatarInEgoMode(entityId: string): boolean {
    const playerId = this.appContext.playerInfo?.playerId;
    if (!playerId || entityId !== playerId) {
      return false;
    }
    const cameraService = this.appContext.services.camera;
    return !cameraService || cameraService.egoView;
  }

  /**
   * Get all rendered entities
   */
  getRenderedEntities(): RenderedEntity[] {
    return Array.from(this.renderedEntities.values());
  }

  /**
   * Get rendered entity by ID
   */
  getRenderedEntity(entityId: string): RenderedEntity | undefined {
    return this.renderedEntities.get(entityId);
  }

  /**
   * Draw pathway lines for debugging
   */
  private async drawPathwayLines(entityId: string, pathway: EntityPathway): Promise<void> {
    try {
      const rendered = this.renderedEntities.get(entityId);
      if (!rendered) {
        return;
      }

      // Remove old pathway lines if they exist
      if (rendered.pathwayLines) {
        rendered.pathwayLines.dispose();
        rendered.pathwayLines = undefined;
      }

      if (pathway.waypoints.length === 0) {
        return; // No waypoints to draw
      }

      const { MeshBuilder, Color3, Vector3 } = await import('@babylonjs/core');

      // Get entity's current position from EntityService
      const entityService = this.appContext.services.entity;
      const clientEntity = entityService ? await entityService.getEntity(entityId) : null;
      const currentPosition = clientEntity?.currentPosition;

      // Build points array: Start from current position, then all waypoints
      const points: Vector3[] = [];

      if (currentPosition) {
        points.push(new Vector3(currentPosition.x, currentPosition.y, currentPosition.z));
      }

      pathway.waypoints.forEach(wp => {
        points.push(new Vector3(wp.target.x, wp.target.y, wp.target.z));
      });

      // Need at least 2 points to draw a line
      if (points.length < 2) {
        return;
      }

      const lines = MeshBuilder.CreateLines(
        `pathway_lines_${entityId}`,
        { points },
        this.scene
      );
      lines.color = new Color3(0, 1, 0); // Green lines

      rendered.pathwayLines = lines;
    } catch (error) {
      ExceptionHandler.handle(error, 'EntityRenderService.drawPathwayLines', { entityId });
    }
  }

  /**
   * Get showPathways setting
   */
  get showPathways(): boolean {
    return this._showPathways;
  }

  /**
   * Set showPathways setting
   */
  set showPathways(value: boolean) {
    this._showPathways = value;
    logger.debug('Pathway visibility changed', { showPathways: value });

    // Update all existing entities
    for (const [entityId, rendered] of this.renderedEntities.entries()) {
      if (value) {
        // Show pathways - redraw if not present
        if (!rendered.pathwayLines) {
          const pathway = this.entityService.getEntityPathway(entityId);
          if (pathway) {
            this.drawPathwayLines(entityId, pathway);
          }
        }
      } else {
        // Hide pathways - remove lines
        if (rendered.pathwayLines) {
          rendered.pathwayLines.dispose();
          rendered.pathwayLines = undefined;
        }
      }
    }
  }

  /**
   * Dispose service (cleanup all entities)
   */
  dispose(): void {
    // Dispose label renderer
    this.entityLabelRenderer.dispose();
    this.speechBubbleRenderer.dispose();

    // Remove all entities
    for (const entityId of Array.from(this.renderedEntities.keys())) {
      this.removeEntity(entityId);
    }

    logger.debug('EntityRenderService disposed');
  }
}
