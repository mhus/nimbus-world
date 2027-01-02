/**
 * TargetingService - Centralized target resolution using Strategy Pattern
 *
 * Provides clean separation between:
 * - Visual targeting (for effects/poses)
 * - Interaction targeting (for server events)
 *
 * Each targeting mode implements a specific strategy for resolving targets.
 */

import { getLogger, isAirBlockTypeId } from '@nimbus/shared';
import type { AppContext } from '../AppContext';
import type {
  Item,
  TargetingMode,
  ResolvedTarget,
  ClientEntity,
  ClientPosition,
} from '@nimbus/shared';
import { Vector3 } from '@babylonjs/core';
import { SelectMode } from './SelectService';

const logger = getLogger('TargetingService');

/** Reach of a hand in blocks, also of items without a range */
export const DEFAULT_RANGE = 5.0;

/** Longest range of an item in blocks */
const MAX_RANGE = 64;

/** Reach of a fist in blocks, the server uses the same value */
export const FIST_RANGE = 3.0;

/** Distance in blocks that a target must have for an item, set by its parameter 'rangeMin' */
export function getItemMinRange(item?: Pick<Item, 'parameters'> | null): number {
  const range = Number(item?.parameters?.rangeMin);
  return range > 0 ? range : 0;
}

/** Range of an item in blocks, set by its parameter 'range' */
export function getItemRange(item?: Pick<Item, 'parameters'> | null): number {
  const range = Number(item?.parameters?.range);
  return range > 0 ? Math.min(range, MAX_RANGE) : DEFAULT_RANGE;
}

/**
 * Client-side block type (matches SelectService's getCurrentSelectedBlock return type)
 */
interface ClientBlock {
  block: {
    position: { x: number; y: number; z: number };
    metadata?: {
      id?: string;
      groupId?: string;
      [key: string]: any;
    };
    [key: string]: any;
  };
  blockType: any;
  [key: string]: any;
}

/**
 * TargetingService - Centralized target resolution
 */
export class TargetingService {
  constructor(private readonly appContext: AppContext) {
    logger.debug('TargetingService initialized');
  }

  /**
   * Resolve target based on targeting mode
   *
   * @param mode Targeting mode
   * @param range Range in blocks, only the default uses the current selection
   * @returns Resolved target or none
   */
  resolveTarget(mode: TargetingMode, range: number = DEFAULT_RANGE): ResolvedTarget {
    const selectService = this.appContext.services.select;
    if (!selectService) {
      logger.warn('SelectService not available');
      return { type: 'none' };
    }

    if (range !== DEFAULT_RANGE) {
      return this.resolveInRange(mode, range);
    }

    // For GROUND and ALL modes, we need to perform fresh raycasts
    // rather than relying on SelectService's current selection
    if (mode === 'GROUND') {
      return this.resolveGround();
    }

    if (mode === 'ALL') {
      return this.resolveAllDynamic();
    }

    // For ENTITY, BLOCK, BOTH - use current selection
    const selectedEntity = selectService.getCurrentSelectedEntity();
    const selectedBlock = selectService.getCurrentSelectedBlock();

    return this.resolveTargetFromSelections(mode, selectedEntity, selectedBlock);
  }

  /**
   * Resolve target of a ranged item: what is hit first in the line of sight
   */
  private resolveInRange(mode: TargetingMode, range: number): ResolvedTarget {
    const selectService = this.appContext.services.select!;
    const aimed = selectService.getSelectedBlockFromPlayer(SelectMode.ALL, range);
    const place = aimed ? this.resolvePlace(aimed) : ({ type: 'none' } as ResolvedTarget);

    if (mode === 'ENTITY' || mode === 'BOTH' || mode === 'ALL') {
      const entity = selectService.getSelectedEntityFromPlayer(range);
      if (entity && !(place.type === 'block' && this.isNearer(place.position, entity.currentPosition))) {
        return this.resolveEntity(entity);
      }
    }
    switch (mode) {
      case 'ENTITY':
        return { type: 'none' };
      case 'ALL':
        return place;
      default:
        return place.type === 'block' ? place : { type: 'none' };
    }
  }

  /**
   * Why an item cannot reach the entity the player looks at.
   *
   * @returns null if there is no entity or if it can be reached
   */
  getReachProblem(range: number, minRange: number): 'tooFar' | 'tooClose' | null {
    const target = this.resolveTarget('BOTH', range);
    if (target.type !== 'entity') {
      return range < DEFAULT_RANGE && this.resolveTarget('BOTH').type === 'entity' ? 'tooFar' : null;
    }
    const player = this.appContext.services.player?.getPosition();
    if (!player) return null;
    const { x, y, z } = target.position;
    return Math.hypot(x - player.x, y - player.y, z - player.z) < minRange ? 'tooClose' : null;
  }

  /** Whether a block is clearly in front of an entity, seen from the player */
  private isNearer(block: ClientPosition, entity: ClientPosition): boolean {
    const player = this.appContext.services.player?.getPosition();
    if (!player) return false;
    const distance = (p: ClientPosition) => Math.hypot(p.x - player.x, p.y - player.y, p.z - player.z);
    return distance(block) + 1 < distance(entity);
  }

  /**
   * Resolve target from explicit selections
   *
   * @param mode Targeting mode
   * @param entity Selected entity (or null)
   * @param block Selected block (or null)
   * @returns Resolved target
   */
  private resolveTargetFromSelections(
    mode: TargetingMode,
    entity: ClientEntity | null,
    block: ClientBlock | null
  ): ResolvedTarget {
    switch (mode) {
      case 'ENTITY':
        return this.resolveEntity(entity);

      case 'BLOCK':
        return this.resolveBlock(block);

      case 'BOTH':
        return this.resolveEntityOrBlock(entity, block);

      case 'GROUND':
        return this.resolveGround();

      case 'ALL':
        return this.resolveAll(entity, block);

      default:
        logger.warn('Unknown targeting mode, defaulting to ALL', { mode });
        return this.resolveAll(entity, block);
    }
  }

  /**
   * ENTITY strategy: Only resolve entity
   */
  private resolveEntity(entity: ClientEntity | null): ResolvedTarget {
    if (!entity) {
      return { type: 'none' };
    }

    const position: ClientPosition = {
      x: entity.currentPosition.x,
      y: entity.currentPosition.y,
      z: entity.currentPosition.z,
    };

    return {
      type: 'entity',
      entity,
      position,
    };
  }

  /**
   * BLOCK strategy: Only resolve block
   */
  private resolveBlock(block: ClientBlock | null): ResolvedTarget {
    if (!block) {
      return { type: 'none' };
    }

    const pos = block.block.position;
    const position: ClientPosition = {
      x: pos.x + 0.5,
      y: pos.y + 0.5,
      z: pos.z + 0.5,
    };

    return {
      type: 'block',
      block: block as any, // Cast to shared ClientBlock type
      position,
    };
  }

  /**
   * BOTH strategy: Entity priority, fallback to block
   */
  private resolveEntityOrBlock(
    entity: ClientEntity | null,
    block: ClientBlock | null
  ): ResolvedTarget {
    if (entity) {
      return this.resolveEntity(entity);
    }
    if (block) {
      return this.resolveBlock(block);
    }
    return { type: 'none' };
  }

  /**
   * GROUND strategy: Use SelectService with BLOCK mode
   *
   * Calls SelectService.getSelectedBlockFromPlayer() to find a block.
   * If a block is found, use it as target. Otherwise return none.
   */
  private resolveGround(): ResolvedTarget {
    const selectService = this.appContext.services.select;
    if (!selectService) {
      return { type: 'none' };
    }

    // Use SelectService with BLOCK mode to find ground block
    const selectedBlock = selectService.getSelectedBlockFromPlayer(SelectMode.BLOCK, DEFAULT_RANGE);

    if (selectedBlock) {
      return this.resolveBlock(selectedBlock);
    }

    return { type: 'none' };
  }

  /**
   * ALL strategy (from current selection): Use current selection first
   *
   * Used when we want to use the current auto-selected entity/block.
   * Fallback to resolveAllDynamic() if no current selection.
   */
  private resolveAll(
    entity: ClientEntity | null,
    block: ClientBlock | null
  ): ResolvedTarget {
    // Priority: entity first (from current selection)
    if (entity) {
      return this.resolveEntity(entity);
    }
    if (block) {
      return this.resolveBlock(block);
    }

    // No current selection - do fresh raycast
    return this.resolveAllDynamic();
  }

  /**
   * ALL strategy (dynamic): Always perform fresh raycast with ALL mode
   *
   * Called for continuous updates to get real-time cursor position.
   * Uses SelectService.getSelectedBlockFromPlayer() with ALL mode.
   * This can return any block or AIR position - it's about the position.
   */
  private resolveAllDynamic(): ResolvedTarget {
    const selectService = this.appContext.services.select;
    if (!selectService) {
      return { type: 'none' };
    }

    // Always check entity first (from current auto-selection)
    const selectedEntity = selectService.getCurrentSelectedEntity();
    if (selectedEntity) {
      return this.resolveEntity(selectedEntity);
    }

    // Use SelectService with ALL mode - can return block or AIR position
    const selectedBlock = selectService.getSelectedBlockFromPlayer(SelectMode.ALL, DEFAULT_RANGE);

    return selectedBlock ? this.resolvePlace(selectedBlock) : { type: 'none' };
  }

  /** A block of a raycast with mode ALL: a solid block, or the air at the end of the ray */
  private resolvePlace(block: ClientBlock): ResolvedTarget {
    const isAir = block.blockType?.name && isAirBlockTypeId(block.blockType.name);
    if (!isAir) {
      return this.resolveBlock(block);
    }
    const pos = block.block.position;
    return {
      type: 'ground',
      position: { x: pos.x + 0.5, y: pos.y + 0.5, z: pos.z + 0.5 },
    };
  }

  /**
   * Check if target should trigger server interaction
   *
   * @param mode Targeting mode
   * @param target Resolved target
   * @returns true if interaction should be sent
   */
  shouldSendInteraction(mode: TargetingMode, target: ResolvedTarget): boolean {
    switch (mode) {
      case 'ENTITY':
        return target.type === 'entity';
      case 'BLOCK':
        return target.type === 'block';
      case 'BOTH':
        return target.type === 'entity' || target.type === 'block';
      case 'GROUND':
      case 'ALL':
        return true; // Always send
      default:
        return true;
    }
  }

  /**
   * Convert ResolvedTarget to legacy format for backward compatibility
   *
   * Used by ShortcutService to emit PlayerService events in the old format.
   */
  toLegacyTarget(target: ResolvedTarget): {
    target?: any;
    targetPosition?: { x: number; y: number; z: number };
  } {
    switch (target.type) {
      case 'entity':
        return {
          target: target.entity,
          targetPosition: {
            x: target.position.x,
            y: target.position.y,
            z: target.position.z,
          },
        };
      case 'block':
        return {
          target: {
            position: {
              x: target.position.x,
              y: target.position.y,
              z: target.position.z,
            },
            block: target.block.block,
            blockType: target.block.blockType,
          },
          targetPosition: {
            x: target.position.x,
            y: target.position.y,
            z: target.position.z,
          },
        };
      case 'ground':
        return {
          target: {
            position: {
              x: target.position.x,
              y: target.position.y,
              z: target.position.z,
            },
            currentPosition: {
              x: target.position.x,
              y: target.position.y,
              z: target.position.z,
            },
          },
          targetPosition: {
            x: target.position.x,
            y: target.position.y,
            z: target.position.z,
          },
        };
      case 'none':
        return {};
    }
  }

  /**
   * Convert ResolvedTarget to SerializableTargetingContext for network transmission
   *
   * @param mode Targeting mode used
   * @param target Resolved target
   * @returns Serializable targeting context for s.u messages
   */
  toSerializableContext(
    mode: TargetingMode,
    target: ResolvedTarget
  ): import('@nimbus/shared').SerializableTargetingContext | undefined {
    if (target.type === 'none') {
      return undefined; // No targeting context needed
    }

    const position = {
      x: target.position.x,
      y: target.position.y,
      z: target.position.z,
    };

    switch (target.type) {
      case 'entity':
        return {
          mode,
          targetType: 'entity',
          entityId: target.entity.id,
          position,
        };
      case 'block':
        return {
          mode,
          targetType: 'block',
          blockPosition: {
            x: target.block.block.position.x,
            y: target.block.block.position.y,
            z: target.block.block.position.z,
          },
          position,
        };
      case 'ground':
        return {
          mode,
          targetType: 'ground',
          position,
        };
    }
  }

  /**
   * Dispose service (currently no cleanup needed)
   */
  dispose(): void {
    logger.debug('TargetingService disposed');
  }
}
