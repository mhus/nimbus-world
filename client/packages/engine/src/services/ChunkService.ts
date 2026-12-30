/**
 * ChunkService - Chunk management and loading
 *
 * Manages chunk registration, loading, unloading, and provides
 * access to chunk data for rendering and gameplay.
 */

import {
    BaseMessage,
    MessageType,
    ChunkCoordinate,
    ChunkRegisterData,
    ChunkDataTransferObject,
    Block,
    Item,
    Shape,
    getLogger,
    ExceptionHandler,
    Backdrop,
    Vector3,
    AudioType,
    itemToBlock,
    type AudioDefinition, ItemBlockRef,
    normalizeBlockTypeId,
    getBlockTypeGroup, BlockType, type AreaData, HeightData,
    type BlockProgressStatusData,
} from '@nimbus/shared';
import type { AppContext } from '../AppContext';
import type { NetworkService } from './NetworkService';
import { ClientChunk } from '../types/ClientChunk';
import type { ClientBlock } from '../types/ClientBlock';
import { DisposableResources } from '../rendering/DisposableResources';
import {
  worldToChunk,
  getChunkKey,
} from '../utils/ChunkUtils';
import { mergeBlockModifier, getBlockPositionKey } from '../utils/BlockModifierMerge';
import { coversFaces, uncoverNeighborFaces } from '../utils/FaceVisibility';
import { decompressSync } from 'fflate';

const logger = getLogger('ChunkService');

/**
 * Determines whether to use fflate for gzip decompression instead of native DecompressionStream.
 * Controlled by VITE_PAKO_MODE: 'all' = always use fflate, 'safari' = only on Safari.
 */
function useFflate(): boolean {
  if (__PAKO_MODE__ === 'all') return true;
  return /^((?!chrome|android).)*safari/i.test(navigator.userAgent);
}

/**
 * Default backdrop configuration used when chunk data doesn't provide backdrop
 */
// const DEFAULT_BACKDROP: Backdrop = {
//     id: 'fadeout'
// };

const DEFAULT_BACKDROP: Backdrop = {
  id: 'none'
};

const ERROR_BLOCK_TYPE: BlockType = {
    name: 'error:block',
    description: 'This block type is used when the specified block type cannot be found.',
    modifiers: {
      0: {
        visibility: {
            shape: Shape.CUBE,
            textures: {
              0: {
                path: '',
                color: '#ff0000'
              }
            }
        }
      }
    }
}
/** Distance in chunks, diagonal steps count as one */
function chunkDistance(cx1: number, cz1: number, cx2: number, cz2: number): number {
  return Math.max(Math.abs(cx1 - cx2), Math.abs(cz1 - cz2));
}

/**
 * Event listener
 */
type EventListener = (...args: any[]) => void;

/**
 * ChunkService - Manages chunks on the client
 *
 * Features:
 * - Chunk registration with server
 * - Dynamic chunk loading based on player position
 * - Chunk unloading for distant chunks
 * - Block access API
 * - Browser-specific render distances
 * - Event emission for rendering
 */
export class ChunkService {
  private chunks = new Map<string, ClientChunk>();
  private eventListeners: Map<string, EventListener[]> = new Map();

  private highDensityDistance: number;
  private lowDensityDistance: number;

  // Track last registered chunk position to avoid redundant network messages
  private lastRegisteredCx: number | undefined;
  private lastRegisteredCz: number | undefined;

  // Track if initial chunks are loaded (to enable physics)
  private initialChunksLoaded: boolean = false;

  constructor(
    private networkService: NetworkService,
    private appContext: AppContext
  ) {
    // Load render and unload distance from config (from URL query parameters)
    this.highDensityDistance = appContext.config?.renderDistance ?? 1;
    this.lowDensityDistance = appContext.config?.unloadDistance ?? 2;

    logger.info('ChunkService initialized', {
      highDensityDistance: this.highDensityDistance,
      lowDensityDistance: this.lowDensityDistance,
    });

  }

  /**
   * Register chunks with server for updates
   *
   * Server will automatically send chunk data for registered chunks.
   * Filters out already-registered chunks to avoid duplicate requests.
   *
   * @param cx
   */
  async registerChunks(cx:number, cz: number): Promise<void> {
      const d = {
          cx: cx,
          cz: cz,
          hr: this.highDensityDistance,
          lr: this.lowDensityDistance
      }
    try {
      // Send registration message (send all coords, not just new ones)
      const message: BaseMessage<ChunkRegisterData> = {
        t: MessageType.CHUNK_REGISTER,
        d: d
      };

      this.networkService.send(message);

      logger.debug('Registered chunks', d);
    } catch (error) {
      throw ExceptionHandler.handleAndRethrow(error, 'ChunkService.registerChunks', d);
    }
  }

  /**
   * Update chunks around a world position
   *
   * Calculates which chunks should be loaded based on render distance
   * and registers them with the server.
   *
   * @param worldX - World X coordinate
   * @param worldZ - World Z coordinate
   */
  updateChunksAroundPosition(worldX: number, worldZ: number): void {
    try {
      const chunkSize = this.appContext.worldInfo?.chunkSize || 16;
      const playerChunk = worldToChunk(worldX, worldZ, chunkSize);
      const chunkX = playerChunk.cx;
      const chunkZ = playerChunk.cz;

      if (chunkX !== this.lastRegisteredCx || chunkZ !== this.lastRegisteredCz) {
        this.lastRegisteredCx = chunkX;
        this.lastRegisteredCz = chunkZ;
        this.registerChunks(chunkX, chunkZ);
        this.unloadDistantChunks(playerChunk.cx, playerChunk.cz);
      }
    } catch (error) {
      ExceptionHandler.handle(error, 'ChunkService.updateChunksAroundPosition', {
        worldX,
        worldZ,
      });
    }
  }

  /**
   * Unload chunks that are too far from player
   *
   * @param playerCx - Player chunk X coordinate
   * @param playerCz - Player chunk Z coordinate
   */
  unloadDistantChunks(playerCx: number, playerCz: number): void {
    try {
      // First, collect all chunks to unload (don't delete during iteration)
      const chunksToUnload: Array<{ key: string; chunk: ClientChunk; distance: number }> = [];

      for (const [key, chunk] of this.chunks) {
        const distance = chunkDistance(chunk.cx, chunk.cz, playerCx, playerCz);

        if (distance > this.lowDensityDistance) {
          chunksToUnload.push({ key, chunk, distance });
        }
      }

      // Now unload all collected chunks
      for (const { key, chunk, distance } of chunksToUnload) {
        const cx = chunk.cx;
        const cz = chunk.cz;

        // Emit event for rendering cleanup BEFORE deleting chunk
        // so RenderService can still access DisposableResources
        this.emit('chunk:unloaded', { cx, cz });

        // Now delete the chunk
        this.chunks.delete(key);

        logger.debug('Unloaded chunk', {
          cx,
          cz,
          distance,
        });
      }

      if (chunksToUnload.length > 0) {
        logger.debug('Unloaded distant chunks', { count: chunksToUnload.length });
      }
    } catch (error) {
      ExceptionHandler.handle(error, 'ChunkService.unloadDistantChunks', {
        playerCx,
        playerCz,
      });
    }
  }

  /**
   * Whether a chunk is close enough to the player to stay loaded
   */
  private isInUnloadDistance(cx: number, cz: number): boolean {
    if (this.lastRegisteredCx === undefined || this.lastRegisteredCz === undefined) {
      return true;
    }
    return chunkDistance(cx, cz, this.lastRegisteredCx, this.lastRegisteredCz) <= this.lowDensityDistance;
  }

  /**
   * Whether the chunk is still the loaded one. Has to be checked after waiting for something:
   * resources added to an unloaded chunk are never disposed.
   */
  private isLoadedChunk(clientChunk: ClientChunk): boolean {
    return this.chunks.get(getChunkKey(clientChunk.cx, clientChunk.cz)) === clientChunk;
  }

  /**
   * Handle chunk update from server (called by ChunkMessageHandler)
   *
   * @param chunks - Array of chunk data from server
   */
  async onChunkUpdate(chunks: ChunkDataTransferObject[]): Promise<void> {
    try {
      // Process chunks sequentially to maintain order
      for (const chunkData of chunks) {
        const key = getChunkKey(chunkData.cx, chunkData.cz);

        if (!this.isInUnloadDistance(chunkData.cx, chunkData.cz)) {
          logger.debug('Player left before the chunk arrived, ignoring', { cx: chunkData.cx, cz: chunkData.cz });
          continue;
        }

        // Decompress chunk data if compressed
        if (chunkData.c) {
          try {
            logger.debug('Decompressing chunk data in ChunkService', {
              cx: chunkData.cx,
              cz: chunkData.cz,
              compressedSize: chunkData.c.length,
            });

            // Decompress the complete ChunkData object
            let decompressedText: string;
            if (useFflate()) {
              const decompressedBytes = decompressSync(new Uint8Array(chunkData.c));
              decompressedText = new TextDecoder().decode(decompressedBytes);
            } else {
              const decompressedStream = new Response(
                new Blob([chunkData.c as BlobPart]).stream().pipeThrough(new DecompressionStream('gzip'))
              );
              decompressedText = await decompressedStream.text();
            }
            const cChunk = JSON.parse(decompressedText);

            // Extract fields from decompressed ChunkData and map to ChunkDataTransferObject
            chunkData.b = cChunk.blocks || [];
            chunkData.h = cChunk.heightData || {};
            chunkData.backdrop = cChunk.backdrop;
            chunkData.a = cChunk.a || [];
            chunkData.deny = cChunk.deny || false;

            // Important: free memory
            chunkData.c = undefined as any;

            logger.debug('Chunk decompressed in ChunkService', {
              cx: chunkData.cx,
              cz: chunkData.cz,
              blocks: chunkData.b.length,
              heightData: chunkData.h ? Object.keys(chunkData.h).length : 0,
            });
          } catch (error) {
            logger.error('Failed to decompress chunk data in ChunkService', {
              cx: chunkData.cx,
              cz: chunkData.cz,
              error: (error as Error).message,
            });
            console.error(error);
            continue;
          }
        }

        // Process blocks into ClientChunk
        const chunkSize = this.appContext.worldInfo?.chunkSize || 16;
        const clientChunkNew = await this.processChunkData(chunkData, chunkSize);

        // The player may have moved on while the data was processed
        if (!this.isInUnloadDistance(chunkData.cx, chunkData.cz)) {
          logger.debug('Player left while the chunk was processed, ignoring', { cx: chunkData.cx, cz: chunkData.cz });
          continue;
        }

        // Not before processing, the chunk may have been unloaded or loaded in the meantime
        const existingChunk = this.chunks.get(key);

        if (existingChunk) {
          // Update existing chunk - copy processed data into existing instance
          logger.debug('Updating existing chunk with new data', {
            cx: chunkData.cx,
            cz: chunkData.cz,
            oldBlocks: existingChunk.blocks.size,
            newBlocks: clientChunkNew.blocks.size,
          });

          existingChunk.blocks = clientChunkNew.blocks;
          existingChunk.heightData = clientChunkNew.heightData;
          existingChunk.statusData = clientChunkNew.statusData;
          existingChunk.backdrop = clientChunkNew.backdrop;
          existingChunk.areaData = clientChunkNew.areaData;
          existingChunk.deny = clientChunkNew.deny;
          existingChunk.isRendered = false;
          existingChunk.isLoaded = true;

          // Emit event for re-rendering
          this.emit('chunk:updated', existingChunk);

          // Reload permanent audio for updated chunk (non-blocking)
          this.loadPermanentAudioForChunk(existingChunk).catch(error => {
            logger.warn('Failed to reload permanent audio for updated chunk (non-blocking)', {
              cx: chunkData.cx,
              cz: chunkData.cz,
              error: (error as Error).message,
            });
          });

          logger.info('Chunk updated and marked for re-rendering', {
            cx: chunkData.cx,
            cz: chunkData.cz,
          });
        } else {
          // Store new chunk
          const clientChunk = clientChunkNew;

          this.chunks.set(key, clientChunk);

          // Mark as loaded AFTER adding to map to ensure atomicity
          clientChunk.isLoaded = true; // All data (blocks + heightData) fully loaded

          // Emit event for rendering
          this.emit('chunk:loaded', clientChunk);

          // Load permanent audio for this chunk (non-blocking)
          this.loadPermanentAudioForChunk(clientChunk).catch(error => {
            logger.warn('Failed to load permanent audio for chunk (non-blocking)', {
              cx: chunkData.cx,
              cz: chunkData.cz,
              error: (error as Error).message,
            });
          });

          logger.debug('Chunk loaded', {
            cx: chunkData.cx,
            cz: chunkData.cz,
            blocks: chunkData.b.length,
            clientBlocks: clientChunk.blocks.size,
          });
        }
      }

      // Check if initial player spawn is ready
      this.checkInitialSpawnReady();
    } catch (error) {
      ExceptionHandler.handle(error, 'ChunkService.onChunkUpdate', {
        count: chunks.length,
      });
    }
  }

  /**
   * Check if initial player spawn is ready
   *
   * Starts teleportation mode for initial spawn on first call
   */
  private checkInitialSpawnReady(): void {
    // Only trigger once
    if (this.initialChunksLoaded) {
      return;
    }

    // Need player service
    const playerService = this.appContext.services.player;
    if (!playerService) {
      return;
    }

    // Get physics service
    const physicsService = this.appContext.services.physics;
    if (!physicsService) {
      return;
    }

    // Mark as handled
    this.initialChunksLoaded = true;

    // Start teleportation mode - PhysicsService will handle the rest
    // It will check for chunk, heightData, blocks and position player automatically
    const playerEntity = physicsService.getEntity('player');
    if (playerEntity) {
      physicsService.teleport(playerEntity, playerEntity.position);
      logger.debug('Initial spawn - teleportation mode started');
    } else {
      logger.warn('Player entity not found for initial spawn');
    }
  }

  private processStatusData(chunkData: ChunkDataTransferObject): Map<string, string> {
      const statusData = new Map<string, string>();
      // Extract status from blocks instead of non-existent 's' property
      for (const block of chunkData.b || []) {
        if (block.status !== undefined) {
          const posKey = getBlockPositionKey(block.position.x, block.position.y, block.position.z);
          statusData.set(posKey, block.status);
        }
      }
      if (chunkData.s) {
          for (const [p, s] of Object.entries(chunkData.s)) {
              statusData.set(p, s);
          }
      }
      return statusData;
  }

  /**
   * Process chunk data from server into a ClientChunk with ClientBlocks
   *
   * Performance-optimized: Processes blocks and height data in a single pass
   *
   * @param chunkData Raw chunk data from server
   * @param chunkSize Chunk size in blocks
   * @returns Processed ClientChunk with merged modifiers and height data
   */
  private async processChunkData(chunkData: ChunkDataTransferObject, chunkSize: number): Promise<ClientChunk> {

    // Normalize blockTypeId for all blocks (convert legacy numbers to strings)
    if (chunkData.b) {
      for (const block of chunkData.b) {
          block.blockTypeId = normalizeBlockTypeId(block.blockTypeId);
      }
    }

    const clientBlocksMap = new Map<string, ClientBlock>();
    const blockTypeService = this.appContext.services.blockType;
    const statusData = this.processStatusData(chunkData);
    const deny = chunkData.deny ?? false;

    // Pre-load all BlockType groups needed for this chunk
    if (blockTypeService && chunkData.b) {
      const groupsToLoad = new Set<string>();
      for (const block of chunkData.b) {
        const group = getBlockTypeGroup(block.blockTypeId);
        groupsToLoad.add(group);
      }

      // Load all groups in parallel
      await Promise.all(
        Array.from(groupsToLoad).map(group => blockTypeService.ensureGroupLoaded(group))
      );

      logger.debug('Pre-loaded BlockType groups for chunk', {
        cx: chunkData.cx,
        cz: chunkData.cz,
        groups: Array.from(groupsToLoad),
      });
    }

    // STEP 1: Use server-provided height data
    const heightData = chunkData.h ?? {};

    if (!blockTypeService) {
      logger.warn('BlockTypeService not available - cannot process blocks');
      const earlyChunk = new ClientChunk(chunkData.cx, chunkData.cz, clientBlocksMap, heightData, statusData, chunkSize);
      earlyChunk.deny = deny;
      return earlyChunk;
    }

    // STEP 1.5: Preload all BlockTypes needed for this chunk
    // Collect unique BlockType IDs from blocks AND items
    const blockTypeIds = new Set(
      (chunkData.b || []).map(block => normalizeBlockTypeId(block.blockTypeId))
    );
    if (chunkData.i && chunkData.i.length > 0) {
      // All items use BlockType 1 (ITEM type)
      blockTypeIds.add('1');
    }
    logger.debug('Preloading BlockTypes for chunk', {
      cx: chunkData.cx,
      cz: chunkData.cz,
      uniqueBlockTypes: blockTypeIds.size,
    });

    // Preload all required chunks in parallel
    await blockTypeService.preloadBlockTypes(Array.from(blockTypeIds));

    // STEP 1.6: Preload unique audio files for all blocks in this chunk
    // This prevents race conditions and reduces redundant function calls
    const audioService = this.appContext.services.audio;
    if (audioService) {
      const uniqueAudioPaths = new Map<string, AudioType | string>();

      // Collect all unique audio paths from blocks (with merged modifiers)
      for (const block of chunkData.b) {
        const blockType = await blockTypeService.getBlockType(block.blockTypeId);
        if (!blockType) {
          continue;
        }

        // Get position key for this block
        const posKey = getBlockPositionKey(block.position.x, block.position.y, block.position.z);

        // Merge block modifiers to get final audio definitions (same as in block processing)
        const currentModifier = mergeBlockModifier(this.appContext, block, blockType, statusData.get(posKey));
        const audioModifier = currentModifier.audio;

        if (audioModifier && audioModifier.length > 0) {
          // Filter for STEPS and COLLISION audio (same as loadBlockAudio logic)
          const audioToPreload = audioModifier.filter(
            (def: AudioDefinition) => (def.type === AudioType.STEPS || def.type === AudioType.COLLISION) && def.enabled
          );

          audioToPreload.forEach((audioDef: AudioDefinition) => {
            // Store path with type for proper pool sizing
            uniqueAudioPaths.set(audioDef.path, audioDef.type);
          });
        }
      }

      // Preload all unique audio files in parallel
      if (uniqueAudioPaths.size > 0) {
        logger.debug('Preloading audio files for chunk', {
          cx: chunkData.cx,
          cz: chunkData.cz,
          uniqueAudioFiles: uniqueAudioPaths.size,
        });

        const audioLoadPromises = Array.from(uniqueAudioPaths.entries()).map(([path, type]) => {
          // Use initial pool size based on audio type (matches loadBlockAudio logic)
          const initialPoolSize = type === AudioType.STEPS ? 3 : 1;
          return audioService.loadSoundIntoPool(path, initialPoolSize).catch((error: Error) => {
            logger.warn('Failed to preload audio file (non-blocking)', {
              path,
              type,
              error: error.message,
            });
          });
        });

        await Promise.all(audioLoadPromises);
      }
    }

    // STEP 2: Process each block - creating ClientBlocks AND collecting height data in ONE pass
    // Process in batches to avoid blocking main thread
    const BATCH_SIZE = 50;
    const blocks = chunkData.b;

    for (let batchStart = 0; batchStart < blocks.length; batchStart += BATCH_SIZE) {
      const batchEnd = Math.min(batchStart + BATCH_SIZE, blocks.length);

      // Process batch
      for (let i = batchStart; i < batchEnd; i++) {
        const block = blocks[i];

        // Get position key for this block
        const posKey = getBlockPositionKey(block.position.x, block.position.y, block.position.z);

        const blockType = await blockTypeService.getBlockType(block.blockTypeId);
        if (!blockType) {
          logger.warn('BlockType not found for block', {
            blockTypeId: block.blockTypeId,
            position: block.position,
            // loadedGroups: blockTypeService.getLoadedGroups(),
            // knownBlockTypeIds: blockTypeService.getAllBlockTypeIds(),
            // knownBlockTypeCount: blockTypeService.getBlockTypeCount(),
          });

          const clientBlock: ClientBlock = {
            block,
            chunk: { cx: chunkData.cx, cz: chunkData.cz },
            blockType: ERROR_BLOCK_TYPE,
            currentModifier: ERROR_BLOCK_TYPE.modifiers['default'],
            isVisible: true,
            isDirty: false,
            lastUpdate: Date.now(),
          };
          clientBlocksMap.set(posKey, clientBlock);
          continue;
        }

      // Merge block modifiers according to priority rules
      const currentModifier = mergeBlockModifier(this.appContext, block, blockType, statusData.get(posKey));

      // Create ClientBlock
      const clientBlock: ClientBlock = {
        block,
        chunk: { cx: chunkData.cx, cz: chunkData.cz },
        blockType,
        currentModifier,
        isVisible: true,
        isDirty: false,
        lastUpdate: Date.now(),
      };

      // Add to map with position key
      clientBlocksMap.set(posKey, clientBlock);

      // Note: Audio files are now preloaded in batch before this loop (STEP 1.6)
      // This prevents race conditions and reduces redundant function calls
      }

      // Yield to main thread after each batch (except last batch)
      if (batchEnd < blocks.length) {
        await new Promise(resolve => setTimeout(resolve, 0));
      }
    }

    // STEP 3: Process items list - add items only at AIR positions
    if (chunkData.i && chunkData.i.length > 0) {
      logger.debug('Processing items for chunk', {
        cx: chunkData.cx,
        cz: chunkData.cz,
        itemCount: chunkData.i.length,
        firstItem: chunkData.i[0],
        firstItemKeys: chunkData.i[0] ? Object.keys(chunkData.i[0]) : [],
      });

      // Process items (now Item[], no Block wrapper)
      const itemList = chunkData.i;
      for (let batchStart = 0; batchStart < itemList.length; batchStart += BATCH_SIZE) {
        const batchEnd = Math.min(batchStart + BATCH_SIZE, itemList.length);

        for (let i = batchStart; i < batchEnd; i++) {
          const item = itemList[i];

          logger.debug('Processing item', {
            index: i,
            itemId: item.name,
            position: item.position,
            keys: item ? Object.keys(item) : [],
          });

          // Validate item
          if (!item || !item.position) {
            logger.warn('Invalid item in chunk', { index: i, item });
            continue;
          }

        // Calculate correct chunk for this item based on its position
        // Don't rely on server's chunk assignment (may be from old buggy data)
        const itemChunkCoord = worldToChunk(item.position.x, item.position.z, chunkSize);

        // Skip if item belongs to different chunk than current one
        if (itemChunkCoord.cx !== chunkData.cx || itemChunkCoord.cz !== chunkData.cz) {
          logger.debug('Item belongs to different chunk, skipping', {
            position: item.position,
            itemId: item.name,
            itemChunk: itemChunkCoord,
            currentChunk: { cx: chunkData.cx, cz: chunkData.cz },
          });
          continue;
        }

        // STEP 1: Check if position is AIR
        const posKey = getBlockPositionKey(
          item.position.x,
          item.position.y,
          item.position.z
        );

        if (clientBlocksMap.has(posKey)) {
          logger.debug('Item skipped - position occupied by block', {
            position: item.position,
            itemId: item.name,
          });
          continue;
        }

        // const filledItem = await itemService.fillItem(item);
        // if (!filledItem) {
        //   logger.warn('Failed to fill Item', {
        //     position: item.position,
        //     itemId: item.name,
        //   });
        //   continue;
        // }

        // STEP 3: Get BlockType 1 (ITEM type)
        const blockType = await blockTypeService.getBlockType('n:1');
        if (!blockType) {
          logger.warn('BlockType n:1 (ITEM) not found');
          continue;
        }

        // STEP 4: Convert Item to Block for rendering
        // Items are converted to blocks only in ChunkService for rendering
        const block = itemToBlock(item);

        // STEP 5: Create ClientBlock with Item reference
        // Use correct chunk coords calculated from item position (not server's chunk)
        const clientBlock: ClientBlock = {
          block,
          chunk: itemChunkCoord, // Use calculated chunk coords, not chunkData coords
          blockType,
          currentModifier: block.modifiers?.['default'] || blockType.modifiers['default'],
          isVisible: true,
          isDirty: false,
          lastUpdate: Date.now(),
          itemBlockRef: item, // Store Item Block Ref
        };

        // Add to map with position key
        clientBlocksMap.set(posKey, clientBlock);

        // Load audio files for this block (non-blocking - loads in background)
        this.loadBlockAudio(clientBlock).catch(error => {
          logger.warn('Failed to load item block audio (non-blocking)', {
            position: clientBlock.block.position,
            error: (error as Error).message,
          });
        });

        logger.debug('Item added to chunk', {
          position: item.position,
          itemId: item.name,
        });
        }

        // Yield to main thread after each batch (except last batch)
        if (batchEnd < itemList.length) {
          await new Promise(resolve => setTimeout(resolve, 0));
        }
      }
    }

    // STEP 4: Process backdrop data - add default backdrop if not provided
    const backdrop = this.processBackdropData(chunkData);

    const areaData = new Array<AreaData>();
    if (chunkData.a) {
        for (const area of chunkData.a) {
            areaData.push(area);
        }
    }

    const clientChunk = new ClientChunk(
      chunkData.cx,
      chunkData.cz,
      clientBlocksMap,
      heightData,
      statusData,
      chunkSize,
    );
    clientChunk.backdrop = backdrop;
    clientChunk.areaData = areaData;
    clientChunk.deny = deny;
    return clientChunk;
  }

  /**
   * Process backdrop data - set default backdrop for sides that are not provided
   */
  private processBackdropData(chunkData: ChunkDataTransferObject): {
    n?: Array<Backdrop>;
    e?: Array<Backdrop>;
    s?: Array<Backdrop>;
    w?: Array<Backdrop>;
  } {
    const backdrop = chunkData.backdrop || {};

    // Set default backdrop for each side if not provided
    return {
      n: backdrop.n && backdrop.n.length > 0 ? backdrop.n : [DEFAULT_BACKDROP],
      e: backdrop.e && backdrop.e.length > 0 ? backdrop.e : [DEFAULT_BACKDROP],
      s: backdrop.s && backdrop.s.length > 0 ? backdrop.s : [DEFAULT_BACKDROP],
      w: backdrop.w && backdrop.w.length > 0 ? backdrop.w : [DEFAULT_BACKDROP],
    };
  }

  /**
   * Get chunk at world block coordinates
   *
   * @param x - Block X coordinate
   * @param z - Block Z coordinate
   * @returns Chunk or undefined if not loaded
   */
  getChunkForBlockPosition(pos : Vector3): ClientChunk | undefined {
    const chunkSize = this.appContext.worldInfo?.chunkSize || 32;
    const { cx, cz } = worldToChunk(pos.x, pos.z, chunkSize);
    return this.chunks.get(getChunkKey(cx, cz));
  }

  /**
   * Get chunk at world block coordinates
   *
   * @param x - Block X coordinate
   * @param z - Block Z coordinate
   * @returns Chunk or undefined if not loaded
   */
  getChunkForBlock(x: number, z: number): ClientChunk | undefined {
    const chunkSize = this.appContext.worldInfo?.chunkSize || 32;
    const { cx, cz } = worldToChunk(x, z, chunkSize);
    return this.chunks.get(getChunkKey(cx, cz));
  }

  /**
   * Get chunk at chunk coordinates
   *
   * @param cx - Chunk X coordinate
   * @param cz - Chunk Z coordinate
   * @returns Chunk or undefined if not loaded
   */
  getChunk(cx: number, cz: number): ClientChunk | undefined {
    return this.chunks.get(getChunkKey(cx, cz));
  }

  /**
   * Get block at world coordinates
   *
   * @param x - World X coordinate
   * @param y - World Y coordinate
   * @param z - World Z coordinate
   * @returns ClientBlock or undefined if not found
   */
  getBlockAt(x: number, y: number, z: number): ClientBlock | undefined {
    const chunkSize = this.appContext.worldInfo?.chunkSize || 32;
    const chunkCoord = worldToChunk(x, z, chunkSize);
    const chunk = this.getChunk(chunkCoord.cx, chunkCoord.cz);

    if (!chunk) {
      return undefined;
    }

    // Look up block in processed data map
    const posKey = getBlockPositionKey(x, y, z);
    return chunk.blocks.get(posKey);
  }

  /**
   * Handle block updates from server (called by BlockUpdateHandler)
   *
   * Updates individual blocks in loaded chunks. Blocks with blockTypeId: 0 are deleted.
   *
   * @param blocks - Array of block updates from server
   */
  async onBlockUpdate(blocks: Block[]): Promise<void> {
    try {
      logger.debug('ChunkService.onBlockUpdate called', {
        blockCount: blocks.length,
      });

      // Normalize blockTypeId for all blocks (convert legacy numbers to strings)
      for (const block of blocks) {
        block.blockTypeId = normalizeBlockTypeId(block.blockTypeId);
      }

      const chunkSize = this.appContext.worldInfo?.chunkSize || 32;
      const blockTypeService = this.appContext.services.blockType;

      if (!blockTypeService) {
        logger.warn('BlockTypeService not available - cannot process block updates');
        return;
      }

      // Preload all BlockTypes needed for these updates
      const blockTypeIds = new Set(
        blocks
          .filter(block => block.blockTypeId !== '0') // Skip deletions
          .map(block => block.blockTypeId)
      );

      if (blockTypeIds.size > 0) {
        logger.debug('Preloading BlockTypes for block updates', {
          uniqueBlockTypes: blockTypeIds.size,
        });
        await blockTypeService.preloadBlockTypes(Array.from(blockTypeIds));
      }

      // Track affected chunks for re-rendering
      const affectedChunks = new Set<string>();

      for (const block of blocks) {
        // Calculate chunk coordinates from block position
        const chunkCoord = worldToChunk(block.position.x, block.position.z, chunkSize);
        const chunkKey = getChunkKey(chunkCoord.cx, chunkCoord.cz);

        // Get chunk
        const clientChunk = this.chunks.get(chunkKey);
        if (!clientChunk) {
          // Chunk not loaded on client - ignore update
          logger.debug('Block update for unloaded chunk, ignoring', {
            position: block.position,
            cx: chunkCoord.cx,
            cz: chunkCoord.cz,
          });
          continue;
        }

        // Get position key
        const posKey = getBlockPositionKey(
          block.position.x,
          block.position.y,
          block.position.z
        );

        // Handle deletion (blockTypeId: '0')
        if (block.blockTypeId === 'air' || block.blockTypeId === '0' || block.blockTypeId === 'n:0') {
          const wasDeleted = clientChunk.blocks.delete(posKey);
          if (wasDeleted) {
            logger.debug('Block deleted', { position: block.position });
            uncoverNeighborFaces(clientChunk.blocks, block.position);
            affectedChunks.add(chunkKey);
          }
          continue;
        }

        // Handle update/create
        const blockType = await blockTypeService.getBlockType(block.blockTypeId);
        if (!blockType) {
          logger.warn('BlockType not found for block update', {
            blockTypeId: block.blockTypeId,
            position: block.position,
            loadedGroups: blockTypeService.getLoadedGroups(),
            knownBlockTypeIds: blockTypeService.getAllBlockTypeIds(),
            knownBlockTypeCount: blockTypeService.getBlockTypeCount(),
          });
          continue;
        }

        // Merge block modifiers
        const currentModifier = mergeBlockModifier(this.appContext, block, blockType, clientChunk.statusData.get(posKey));
        if (currentModifier.visibility == undefined) {
          // fallback default visibility
          currentModifier.visibility = {
            shape: 0
          };
        }

        // Create/update ClientBlock
        const clientBlock: ClientBlock = {
          block,
          chunk: { cx: chunkCoord.cx, cz: chunkCoord.cz },
          blockType,
          currentModifier,
          isVisible: true,
          isDirty: true,
          lastUpdate: Date.now(),
        };

        // Update in chunk
        clientChunk.blocks.set(posKey, clientBlock);
        if (!coversFaces(blockType)) {
          uncoverNeighborFaces(clientChunk.blocks, block.position);
        }

        // Load audio files for this block (non-blocking - loads in background)
        this.loadBlockAudio(clientBlock).catch(error => {
          logger.warn('Failed to load block audio on update (non-blocking)', {
            position: clientBlock.block.position,
            error: (error as Error).message,
          });
        });

        // Update permanent audio for this block (non-blocking)
        this.updatePermanentAudioForBlock(clientChunk, clientBlock, posKey).catch(error => {
          logger.warn('Failed to update permanent audio on block update (non-blocking)', {
            position: clientBlock.block.position,
            error: (error as Error).message,
          });
        });

        affectedChunks.add(chunkKey);

        logger.debug('Block updated', {
          position: block.position,
          blockTypeId: block.blockTypeId,
        });
      }

      // Emit events for affected chunks (triggers re-rendering)
      for (const chunkKey of affectedChunks) {
        const chunk = this.chunks.get(chunkKey);
        if (chunk) {
          // Mark for re-rendering
          chunk.isRendered = false;
          this.emit('chunk:updated', chunk);
          logger.debug('🔵 Emitting chunk:updated event', { chunkKey });
        }
      }

      logger.debug('🔵 Block updates applied', {
        totalBlocks: blocks.length,
        affectedChunks: affectedChunks.size,
      });
    } catch (error) {
      ExceptionHandler.handle(error, 'ChunkService.onBlockUpdate', {
        count: blocks.length,
      });
    }
  }

  /**
   * Handle block progress status update from server (b.ps).
   * Updates statusData in the affected chunk, re-merges block modifiers, and triggers re-rendering.
   *
   * @param data - Block progress status data with chunk coordinates and status map
   */
  async onBlockProgressStatusUpdate(data: BlockProgressStatusData): Promise<void> {
    try {
      const chunkKey = getChunkKey(data.cx, data.cz);
      const clientChunk = this.chunks.get(chunkKey);
      if (!clientChunk) {
        logger.debug('Block progress status update for unloaded chunk, ignoring', { cx: data.cx, cz: data.cz });
        return;
      }

      const blockTypeService = this.appContext.services.blockType!;
      let changed = false;

      for (const [posKey, status] of Object.entries(data.s)) {
        // The server sends an empty status for a removed one
        if (!status) {
          clientChunk.statusData.delete(posKey);
        } else {
          clientChunk.statusData.set(posKey, status);
        }

        // Re-merge modifier for the affected block
        const clientBlock = clientChunk.blocks.get(posKey);
        if (clientBlock) {
          const blockType = await blockTypeService.getBlockType(clientBlock.block.blockTypeId);
          if (blockType) {
            clientBlock.currentModifier = mergeBlockModifier(
              this.appContext, clientBlock.block, blockType, status || undefined
            );
            clientBlock.isDirty = true;
            changed = true;
          }
        }
      }

      if (changed && this.isLoadedChunk(clientChunk)) {
        clientChunk.isRendered = false;
        this.emit('chunk:updated', clientChunk);
        logger.debug('Block progress status applied', { chunkKey, entries: Object.keys(data.s).length });
      }
    } catch (error) {
      ExceptionHandler.handle(error, 'ChunkService.onBlockProgressStatusUpdate', {
        cx: data.cx, cz: data.cz,
      });
    }
  }

  /**
   * Handle item updates from server (new method that receives Items, not Blocks)
   *
   * Receives Item[] from server, fills them with ItemType data, converts to Blocks,
   * and updates the chunks.
   *
   * @param items - Array of item updates from server
   */
  async onItemUpdate(items: ItemBlockRef[]): Promise<void> {
    try {
      logger.debug('🔵 ChunkService.onItemUpdate called', {
        itemCount: items.length,
      });

      const chunkSize = this.appContext.worldInfo?.chunkSize || 32;
      const blockTypeService = this.appContext.services.blockType;
      const itemService = this.appContext.services.item;

      if (!blockTypeService) {
        logger.warn('BlockTypeService not available - cannot process item updates');
        return;
      }

      if (!itemService) {
        logger.warn('ItemService not available - cannot process item updates');
        return;
      }

      // Preload BlockType 1 (ITEM)
      await blockTypeService.preloadBlockTypes(["n:1"]);

      // Track affected chunks for re-rendering
      const affectedChunks = new Set<string>();

      for (const item of items) {
        // Check if this is a delete marker
        if (item.texture === '__deleted__') {
          // Handle deletion
          const chunkCoord = worldToChunk(item.position.x, item.position.z, chunkSize);
          const chunkKey = getChunkKey(chunkCoord.cx, chunkCoord.cz);
          const clientChunk = this.chunks.get(chunkKey);

          if (!clientChunk) {
            logger.debug('Item delete for unloaded chunk, ignoring', {
              position: item.position,
              cx: chunkCoord.cx,
              cz: chunkCoord.cz,
            });
            continue;
          }

          const posKey = getBlockPositionKey(item.position.x, item.position.y, item.position.z);
          const existingBlock = clientChunk.blocks.get(posKey);

          // Only delete if an item exists at this position
          if (existingBlock && existingBlock.block.blockTypeId === 'n:1') {
            const wasDeleted = clientChunk.blocks.delete(posKey);
            if (wasDeleted) {
              logger.debug('Item deleted', {
                position: item.position,
                itemId: item.name,
              });
              affectedChunks.add(chunkKey);
            }
          }
          continue;
        }

        // Calculate chunk coordinates
        const chunkCoord = worldToChunk(item.position.x, item.position.z, chunkSize);
        const chunkKey = getChunkKey(chunkCoord.cx, chunkCoord.cz);

        // Get chunk
        const clientChunk = this.chunks.get(chunkKey);
        if (!clientChunk) {
          logger.debug('Item update for unloaded chunk, ignoring', {
            position: item.position,
            cx: chunkCoord.cx,
            cz: chunkCoord.cz,
          });
          continue;
        }

        // Get position key
        const posKey = getBlockPositionKey(
          item.position.x,
          item.position.y,
          item.position.z
        );

        // Get existing block at this position
        const existingBlock = clientChunk.blocks.get(posKey);

        // Check if position is AIR or already has an item
        const isAir = !existingBlock;
        const isItem = existingBlock && existingBlock.block.blockTypeId === 'n:1';

        if (!isAir && !isItem) {
          logger.debug('Item add/update ignored - position occupied by non-item block', {
            position: item.position,
            existingBlockTypeId: existingBlock.block.blockTypeId,
            itemId: item.name,
          });
          continue;
        }

        // Get BlockType 1 (ITEM)
        const blockType = await blockTypeService.getBlockType('n:1');
        if (!blockType) {
          logger.warn('BlockType 1 (ITEM) not found');
          continue;
        }

        // Convert Item to Block
        const block = itemToBlock(item);

        // Create/update ClientBlock with Item reference
        const clientBlock: ClientBlock = {
          block,
          chunk: { cx: chunkCoord.cx, cz: chunkCoord.cz },
          blockType,
          currentModifier: block.modifiers?.['default'] || blockType.modifiers['default'],
          isVisible: true,
          isDirty: true,
          lastUpdate: Date.now(),
          itemBlockRef: item, // Store complete Item
        };

        // Update in chunk
        clientChunk.blocks.set(posKey, clientBlock);

        // Load audio files for this block (non-blocking)
        this.loadBlockAudio(clientBlock).catch(error => {
          logger.warn('Failed to load item update audio (non-blocking)', {
            position: clientBlock.block.position,
            error: (error as Error).message,
          });
        });

        affectedChunks.add(chunkKey);

        logger.debug('Item added/updated', {
          position: item.position,
          itemId: item.name,
          wasUpdate: isItem,
        });
      }

      // Emit events for affected chunks (triggers re-rendering)
      for (const chunkKey of affectedChunks) {
        const chunk = this.chunks.get(chunkKey);
        if (chunk) {
          // Mark for re-rendering
          chunk.isRendered = false;
          this.emit('chunk:updated', chunk);
          logger.debug('🔵 Emitting chunk:updated event for items', { chunkKey });
        }
      }

      logger.debug('🔵 Item updates applied', {
        totalItems: items.length,
        affectedChunks: affectedChunks.size,
      });
    } catch (error) {
      ExceptionHandler.handle(error, 'ChunkService.onItemUpdate', {
        count: items.length,
      });
    }
  }

  /**
   * Get high density distance (render distance in chunks)
   */
  getHighDensityDistance(): number {
    return this.highDensityDistance;
  }

  /**
   * Get low density distance (unload distance in chunks)
   */
  getLowDensityDistance(): number {
    return this.lowDensityDistance;
  }

  /**
   * Get total number of loaded chunks
   */
  getLoadedChunkCount(): number {
    return this.chunks.size;
  }

  /**
   * Get all loaded chunks
   */
  getAllChunks(): ClientChunk[] {
    return Array.from(this.chunks.values());
  }

  /**
   * Redraw a specific chunk
   *
   * Marks the chunk as not rendered and emits update event to trigger re-rendering
   *
   * @param chunkX - Chunk X coordinate
   * @param chunkZ - Chunk Z coordinate
   * @returns True if chunk was found and marked for redraw, false otherwise
   */
  redrawChunk(chunkX: number, chunkZ: number): boolean {
    const chunkKey = getChunkKey(chunkX, chunkZ);
    const chunk = this.chunks.get(chunkKey);

    if (!chunk) {
      logger.warn('Cannot redraw chunk - chunk not loaded', { chunkX, chunkZ });
      return false;
    }

    // Mark for re-rendering
    chunk.isRendered = false;
    this.emit('chunk:updated', chunk);

    logger.debug('Chunk marked for redraw', { chunkX, chunkZ, chunkKey });
    return true;
  }

  /**
   * Redraw all loaded chunks
   *
   * Marks all loaded chunks as not rendered and emits update events to trigger re-rendering
   *
   * @returns Number of chunks marked for redraw
   */
  redrawAllChunks(): number {
    const chunks = Array.from(this.chunks.values());

    logger.debug('Redrawing all chunks', { count: chunks.length });

    for (const chunk of chunks) {
      chunk.isRendered = false;
      this.emit('chunk:updated', chunk);
    }

    logger.debug('All chunks marked for redraw', { count: chunks.length });
    return chunks.length;
  }

  /**
   * Recalculate all currentModifiers for all blocks in all loaded chunks
   *
   * This should be called when WorldInfo changes (status, seasonStatus, seasonProgress)
   * as these values affect modifier merging.
   *
   * @returns Number of blocks whose modifiers were recalculated
   */
  recalculateAllModifiers(): number {
    const chunks = Array.from(this.chunks.values());
    let blockCount = 0;

    logger.debug('Recalculating all block modifiers', { chunkCount: chunks.length });

    for (const chunk of chunks) {
      // Iterate over all blocks in chunk
      for (const clientBlock of chunk.blocks.values()) {
        const posKey = getBlockPositionKey(
          clientBlock.block.position.x,
          clientBlock.block.position.y,
          clientBlock.block.position.z
        );

        // Recalculate currentModifier using current WorldInfo
        const newModifier = mergeBlockModifier(
          this.appContext,
          clientBlock.block,
          clientBlock.blockType,
          chunk.statusData.get(posKey)
        );

        // Update currentModifier
        clientBlock.currentModifier = newModifier;
        blockCount++;
      }

      // Mark chunk for re-rendering
      chunk.isRendered = false;
    }

    logger.debug('All block modifiers recalculated', { blockCount, chunkCount: chunks.length });
    return blockCount;
  }

  /**
   * Recalculate modifiers and redraw all chunks
   *
   * Convenience method that recalculates all modifiers and then triggers re-rendering.
   * Should be called when WorldInfo status or season changes.
   *
   * @returns Object with blockCount and chunkCount
   */
  recalculateAndRedrawAll(): { blockCount: number; chunkCount: number } {
    logger.debug('Recalculating modifiers and redrawing all chunks');

    const blockCount = this.recalculateAllModifiers();
    const chunkCount = this.redrawAllChunks();

    logger.debug('Recalculation and redraw complete', { blockCount, chunkCount });

    return { blockCount, chunkCount };
  }

  /**
   * Add event listener
   */
  on(event: string, listener: EventListener): void {
    const listeners = this.eventListeners.get(event) || [];
    listeners.push(listener);
    this.eventListeners.set(event, listeners);
  }

  /**
   * Remove event listener
   */
  off(event: string, listener: EventListener): void {
    const listeners = this.eventListeners.get(event);
    if (listeners) {
      const index = listeners.indexOf(listener);
      if (index !== -1) {
        listeners.splice(index, 1);
      }
    }
  }

  /**
   * Preload audio files for a ClientBlock into the sound pool
   * Preloads step and collision audio so they're ready when needed
   * Audio is retrieved from currentModifier at playback time (not stored in ClientBlock)
   *
   * @param clientBlock - The client block to preload audio for
   */
  private async loadBlockAudio(clientBlock: ClientBlock): Promise<void> {
    const audioService = this.appContext.services.audio;
    if (!audioService) {
      return; // AudioService not available
    }

    const audioModifier = clientBlock.currentModifier.audio;
    if (!audioModifier || audioModifier.length === 0) {
      return; // No audio defined
    }

    // Filter for step and collision audio (enabled)
    const audioToPreload = audioModifier.filter(
      def => (def.type === AudioType.STEPS || def.type === AudioType.COLLISION) && def.enabled
    );

    if (audioToPreload.length === 0) {
      return; // No audio to preload
    }

    // Preload all audio files into the sound pool
    for (const audioDef of audioToPreload) {
      try {
        // Load into pool with initial pool size based on type
        const initialPoolSize = audioDef.type === AudioType.STEPS ? 3 : 1;
        await audioService.loadSoundIntoPool(audioDef.path, initialPoolSize);

        logger.debug('Audio preloaded into pool', {
          path: audioDef.path,
          type: audioDef.type,
          blockTypeId: clientBlock.blockType.name,
        });
      } catch (error) {
        logger.warn('Failed to preload block audio', {
          path: audioDef.path,
          type: audioDef.type,
          blockTypeId: clientBlock.blockType.name,
          error: (error as Error).message,
        });
      }
    }
  }

  /**
   * Load permanent audio for all blocks in a chunk
   * Creates spatial ambient sounds that play continuously while chunk is visible
   *
   * @param clientChunk - The client chunk to load permanent audio for
   */
  private async loadPermanentAudioForChunk(clientChunk: ClientChunk): Promise<void> {
    const audioService = this.appContext.services.audio;
    if (!audioService) {
      return; // AudioService not available
    }

    // Initialize permanent audio map if needed.
    // On a chunk update the previous sounds were already disposed via
    // resourcesToDispose (unloadChunk), so clear the map to drop stale
    // disposed references for positions that no longer have permanent audio.
    if (!clientChunk.permanentAudioSounds) {
      clientChunk.permanentAudioSounds = new Map();
    } else {
      clientChunk.permanentAudioSounds.clear();
    }

    // Iterate over all blocks in the chunk
    for (const clientBlock of clientChunk.blocks.values()) {
      const posKey = getBlockPositionKey(
        clientBlock.block.position.x,
        clientBlock.block.position.y,
        clientBlock.block.position.z
      );

      const audioModifier = clientBlock.currentModifier.audio;
      if (!audioModifier || audioModifier.length === 0) {
        continue; // No audio defined for this block
      }

      // Filter for permanent audio - only use first enabled one
      const permanentAudioDefs = audioModifier.filter(
        def => def.type === AudioType.PERMANENT && def.enabled
      );

      if (permanentAudioDefs.length === 0) {
        continue; // No permanent audio for this block
      }

      // Use only the first enabled permanent audio definition
      const audioDef = permanentAudioDefs[0];

      try {
        // Create permanent sound for this block
        const sound = await audioService.createPermanentSoundForBlock(clientBlock, audioDef);

        if (!this.isLoadedChunk(clientChunk)) {
          sound?.dispose();
          return;
        }

        if (sound) {
          // Ensure resourcesToDispose exists
          if (!clientChunk.resourcesToDispose) {
            clientChunk.resourcesToDispose = new DisposableResources();
          }

          // Add sound to disposable resources (will be disposed when chunk unloads)
          clientChunk.resourcesToDispose.add(sound);

          // Track sound by block position for updates
          clientChunk.permanentAudioSounds.set(posKey, sound);

          // Start playing (deferred sound will wait for audio unlock if needed)
          sound.play();

          logger.debug('Permanent sound registered for block (will play when audio unlocks)', {
            path: audioDef.path,
            blockTypeId: clientBlock.blockType.name,
            position: clientBlock.block.position,
          });
        }
      } catch (error) {
        logger.warn('Failed to create permanent sound for block', {
          path: audioDef.path,
          blockTypeId: clientBlock.blockType.name,
          position: clientBlock.block.position,
          error: (error as Error).message,
        });
      }
    }
  }

  /**
   * Update permanent audio for a single block after block update
   * Stops old sound and starts new sound if audio definition changed
   *
   * @param clientChunk - The client chunk containing the block
   * @param clientBlock - The updated client block
   * @param posKey - Block position key
   */
  private async updatePermanentAudioForBlock(
    clientChunk: ClientChunk,
    clientBlock: ClientBlock,
    posKey: string
  ): Promise<void> {
    const audioService = this.appContext.services.audio;
    if (!audioService) {
      return;
    }

    // Initialize permanent audio map if needed
    if (!clientChunk.permanentAudioSounds) {
      clientChunk.permanentAudioSounds = new Map();
    }

    // Stop and dispose old sound if it exists
    const oldSound = clientChunk.permanentAudioSounds.get(posKey);
    if (oldSound) {
      try {
        oldSound.stop();
        oldSound.dispose();
        clientChunk.permanentAudioSounds.delete(posKey);
        logger.debug('Stopped old permanent sound for block update', {
          position: clientBlock.block.position,
        });
      } catch (error) {
        logger.warn('Failed to stop old permanent sound', {
          position: clientBlock.block.position,
          error: (error as Error).message,
        });
      }
    }

    // Check if block has permanent audio
    const audioModifier = clientBlock.currentModifier.audio;
    if (!audioModifier || audioModifier.length === 0) {
      return; // No audio defined
    }

    // Filter for permanent audio - only use first enabled one
    const permanentAudioDefs = audioModifier.filter(
      def => def.type === AudioType.PERMANENT && def.enabled
    );

    if (permanentAudioDefs.length === 0) {
      return; // No permanent audio
    }

    // Use only the first enabled permanent audio definition
    const audioDef = permanentAudioDefs[0];

    try {
      // Create new permanent sound for this block
      const sound = await audioService.createPermanentSoundForBlock(clientBlock, audioDef);

      if (!this.isLoadedChunk(clientChunk)) {
        sound?.dispose();
        return;
      }

      if (sound) {
        // Ensure resourcesToDispose exists
        if (!clientChunk.resourcesToDispose) {
          clientChunk.resourcesToDispose = new DisposableResources();
        }

        // Add sound to disposable resources
        clientChunk.resourcesToDispose.add(sound);

        // Track sound by block position
        clientChunk.permanentAudioSounds.set(posKey, sound);

        // Start playing (deferred sound will wait for audio unlock if needed)
        sound.play();

        logger.debug('Permanent sound registered for block update (will play when audio unlocks)', {
          path: audioDef.path,
          blockTypeId: clientBlock.blockType.name,
          position: clientBlock.block.position,
        });
      }
    } catch (error) {
      logger.warn('Failed to create permanent sound for block update', {
        path: audioDef.path,
        blockTypeId: clientBlock.blockType.name,
        position: clientBlock.block.position,
        error: (error as Error).message,
      });
    }
  }

  /**
   * Emit event
   */
  private emit(event: string, ...args: any[]): void {
    const listeners = this.eventListeners.get(event);
    if (listeners) {
      listeners.forEach(listener => {
        try {
          listener(...args);
        } catch (error) {
          ExceptionHandler.handle(error, 'ChunkService.emit', { event });
        }
      });
    }
  }

}
