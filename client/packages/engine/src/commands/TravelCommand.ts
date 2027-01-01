/**
 * TravelCommand - Moves the player to a place chosen on the map
 *
 * Usage: travel <x> <y> <z>
 * The splash screen of the world covers the loading of the chunks, it is removed when the player has arrived.
 */

import { Vector3 } from '@babylonjs/core';
import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';
import { showWorldSplashScreen } from '../utils/worldSplashScreen';

export class TravelCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'travel';
  }

  description(): string {
    return 'Travels to coordinates behind the splash screen (travel <x> <y> <z>)';
  }

  execute(parameters: any[]): any {
    // Not toNumber, it makes 0 of an invalid text
    const [x, y, z] = parameters.map(Number);
    if (parameters.length !== 3 || [x, y, z].some(isNaN)) {
      return { error: 'Invalid arguments, x, y and z are needed' };
    }

    const physicsService = this.appContext.services.physics;
    const player = physicsService?.getEntity('player');
    if (!physicsService || !player) {
      return { error: 'Player not available' };
    }

    showWorldSplashScreen(this.appContext);
    physicsService.teleport(player, new Vector3(x, y, z));
    return `Travelling to ${x}, ${y}, ${z}`;
  }
}
