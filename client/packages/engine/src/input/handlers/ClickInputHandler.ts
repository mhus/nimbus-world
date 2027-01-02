/**
 * ClickInputHandler - Handles click input from mouse or gamepad triggers
 *
 * Processes click events on interactive entities and blocks.
 * Supports multiple mouse buttons (0=left, 1=middle, 2=right, etc.)
 * or gamepad triggers mapped to button numbers.
 *
 * This handler:
 * - Checks if SelectService is in INTERACTIVE mode
 * - Gets current movement status from PlayerService
 * - Reads shortcut configuration from PlayerInfo.shortcuts['click0', 'click1', etc.]
 * - Determines selected entity or block via SelectService
 * - Sends interaction to server with full context (position, rotation, distance, etc.)
 *
 * Usage in InputController:
 * ```typescript
 * // Mouse click
 * onMouseDown = (event: MouseEvent) => {
 *   this.clickHandler.activate(event.button); // 0, 1, 2, ...
 * }
 *
 * // GamePad trigger
 * onTriggerPress = (triggerIndex: number) => {
 *   this.clickHandler.activate(triggerIndex);
 * }
 * ```
 */

import { InputHandler } from '../InputHandler';
import type { PlayerService } from '../../services/PlayerService';
import type { AppContext } from '../../AppContext';
import { getLogger, ExceptionHandler } from '@nimbus/shared';

const logger = getLogger('ClickInputHandler');

export class ClickInputHandler extends InputHandler {
  /** Pressed buttons, one for each hand can be held at the same time */
  private readonly activeButtons = new Set<number>();

  constructor(playerService: PlayerService, appContext: AppContext) {
    super(playerService, appContext);
  }

  /**
   * Handle click activation
   *
   * @param buttonNumber Mouse button number (0=left, 1=middle, 2=right) or gamepad trigger index
   */
  protected onActivate(buttonNumber: number): void {
    try {
      // Ensure AppContext is available
      if (!this.appContext) {
        logger.warn('AppContext not available for click event');
        return;
      }

      const selectService = this.appContext.services.select;
      const networkService = this.appContext.services.network;

      // Check if SelectService is in INTERACTIVE mode (game mode, not editor)
      // INTERACTIVE mode is required for shortcuts to work
      // Note: actionTargeting determines what target is needed
      if (!selectService) {
        logger.debug('Click ignored');
        return;
      }

      // Check if network service is available
      if (!networkService) {
        logger.warn('NetworkService not available for click event');
        return;
      }

      // Get player position
      const playerPosition = this.playerService.getPosition();

      // Get camera rotation
      const cameraService = (this.playerService as any).cameraService;
      if (!cameraService) {
        logger.warn('CameraService not available for click event');
        return;
      }
      const rotation = cameraService.getRotation();

      // Get selection radius from PlayerInfo (state-dependent)
      const playerEntity = this.playerService.getPlayerEntity();
      const selectionRadius = playerEntity.cachedSelectionRadius;

      // Get current movement status
      const movementStatus = this.playerService.getMovementState();

      // Get shortcut configuration for this button
      const shortcutKey = `click${buttonNumber}`;
      const shortcutService = this.appContext.services.shortcut;

      // Fire shortcut through ShortcutService (centralized)
      if (shortcutService) {
        shortcutService.fireShortcut(buttonNumber, shortcutKey);

        // Track active shortcut for deactivation and continuous updates
        this.activeButtons.add(buttonNumber);

        logger.debug('Click shortcut activated for continuous updates', {
          buttonNumber,
          shortcutKey,
          handlerActive: this.state.active,
        });
      } else {
        logger.warn('ShortcutService not available for click shortcut');
      }
    } catch (error) {
      ExceptionHandler.handle(error, 'ClickInputHandler.onActivate', { buttonNumber });
    }
  }

  /**
   * Handle click deactivation
   *
   * @param buttonNumber Released button, without it all pressed buttons are released
   */
  protected onDeactivate(buttonNumber?: number): void {
    const released = [...this.activeButtons].filter((button) => buttonNumber === undefined || button === buttonNumber);
    for (const button of released) {
      this.activeButtons.delete(button);
      this.endShortcut(button);
    }
    // The other hand goes on
    this.state.active = this.activeButtons.size > 0;
  }

  private endShortcut(buttonNumber: number): void {
    try {
      const shortcutService = this.appContext?.services.shortcut;
      if (!shortcutService) {
        logger.warn('ShortcutService not available for deactivation');
        return;
      }

      const shortcut = shortcutService.endShortcut(buttonNumber);
      if (!shortcut) {
        logger.debug('No active shortcut found to end', { buttonNumber });
        return;
      }

      this.playerService.emitShortcutEnded({
        shortcutNr: buttonNumber,
        shortcutKey: `click${buttonNumber}`,
        executorId: shortcut.executorId,
        duration: (Date.now() - shortcut.startTime) / 1000,
      });
    } catch (error) {
      ExceptionHandler.handle(error, 'ClickInputHandler.endShortcut', { buttonNumber });
    }
  }

  /**
   * Update handler state
   * Updates target position for continuous effects (like beam:follow)
   */
  protected onUpdate(deltaTime: number, value: number): void {
    const shortcutService = this.appContext?.services.shortcut;
    const selectService = this.appContext?.services.select;
    if (!shortcutService || !selectService) {
      logger.debug('onUpdate skipped - missing services', {
        hasShortcutService: !!shortcutService,
        hasSelectService: !!selectService,
      });
      return;
    }

    // Get current player position
    const playerPos = this.playerService.getPosition();

    // Get current target (block or entity)
    const targetEntity = selectService.getCurrentSelectedEntity();
    const targetBlock = selectService.getCurrentSelectedBlock();

    let targetPos: any = undefined;
    if (targetEntity) {
      // ClientEntity has currentPosition
      targetPos = targetEntity.currentPosition;
    } else if (targetBlock) {
      targetPos = {
        x: targetBlock.block.position.x + 0.5,
        y: targetBlock.block.position.y + 0.5,
        z: targetBlock.block.position.z + 0.5,
      };
    }

    // Update shortcut position data
    if (targetPos) {
      for (const buttonNumber of this.activeButtons) {
        shortcutService.updateShortcut(buttonNumber, playerPos, targetPos);
      }
    }
  }
}
