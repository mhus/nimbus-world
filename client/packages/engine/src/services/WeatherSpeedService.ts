/**
 * WeatherSpeedService - Bad weather slows down players that are not under a roof
 */

import { getLogger } from '@nimbus/shared';
import type { AppContext } from '../AppContext';
import { StackName, type Modifier } from './ModifierService';
import { isUnderRoof } from './physics/Roof';

const logger = getLogger('WeatherSpeedService');

/** Same as the layer of the weather in the stacks of the light */
const PRIORITY = 50;

const ROOF_CHECK_INTERVAL_MS = 500;

export class WeatherSpeedService {
  private modifier?: Modifier<number>;
  private roofCheck?: ReturnType<typeof setInterval>;

  constructor(private readonly appContext: AppContext) {}

  /**
   * @param factor of the normal walking speed, 1 ends the effect
   */
  setFactor(factor: number): void {
    this.dispose();
    if (factor === 1) {
      return;
    }
    const stack = this.appContext.services.modifier?.getModifierStack<number>(StackName.PLAYER_SPEED);
    if (!stack) {
      logger.error('Player speed stack not available');
      return;
    }
    this.modifier = stack.addModifier(factor, PRIORITY);
    this.roofCheck = setInterval(() => this.checkRoof(), ROOF_CHECK_INTERVAL_MS);
    this.checkRoof();
  }

  dispose(): void {
    clearInterval(this.roofCheck);
    this.roofCheck = undefined;
    this.modifier?.close();
    this.modifier = undefined;
  }

  private checkRoof(): void {
    const { chunk, player } = this.appContext.services;
    if (chunk && player) {
      this.modifier?.setEnabled(!isUnderRoof(chunk, player.getPlayerEntity().position));
    }
  }
}
