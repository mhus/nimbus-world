/**
 * WeatherSpeedCommand - Walking speed in the current weather
 */

import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';
import { WeatherSpeedService } from '../services/WeatherSpeedService';

/**
 * Weather speed command, sent by the server when the weather changes
 *
 * Usage:
 *   /weatherSpeed 0.9   - 10 % slower, not under a roof
 *   /weatherSpeed 1     - Normal speed
 */
export class WeatherSpeedCommand extends CommandHandler {
  private readonly weatherSpeed: WeatherSpeedService;

  constructor(appContext: AppContext) {
    super();
    this.weatherSpeed = new WeatherSpeedService(appContext);
  }

  name(): string {
    return 'weatherSpeed';
  }

  description(): string {
    return 'Set the factor of the walking speed in the current weather (/weatherSpeed <factor>, 1 = normal)';
  }

  async execute(parameters: any[]): Promise<any> {
    const factor = Number(parameters[0]);
    if (!(factor > 0)) {
      return { error: 'Usage: weatherSpeed <factor greater than 0>' };
    }
    this.weatherSpeed.setFactor(factor);
    return { factor };
  }
}
