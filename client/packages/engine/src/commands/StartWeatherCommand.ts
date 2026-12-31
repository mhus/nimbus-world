/**
 * StartWeatherCommand - Start a weather and stop the last one
 */

import { CommandHandler } from './CommandHandler';
import { getLogger } from '@nimbus/shared';
import type { AppContext } from '../AppContext';

const logger = getLogger('StartWeatherCommand');

/**
 * Start weather command, sent by the server when the weather of a hex changes
 *
 * Usage:
 *   startWeather <name> [<parameter> <value> ...]
 *
 * Examples:
 *   startWeather("rain", "intensity", 80, "fogDensity", 0.2)
 *   startWeather("clear")
 */
export class StartWeatherCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'startWeather';
  }

  description(): string {
    return 'Start a weather by the name of its environment script, the last weather ends';
  }

  async execute(parameters: any[]): Promise<any> {
    const environmentService = this.appContext.services.environment;
    if (!environmentService) {
      logger.error('EnvironmentService not available');
      return { error: 'EnvironmentService not available' };
    }

    const [name, ...values] = parameters;
    if (typeof name !== 'string' || name.trim() === '' || values.length % 2 !== 0) {
      logger.error('Usage: startWeather <name> [<parameter> <value> ...]');
      return { error: 'Usage: startWeather <name> [<parameter> <value> ...]' };
    }

    const scriptParameters: Record<string, any> = {};
    for (let i = 0; i < values.length; i += 2) {
      scriptParameters[String(values[i])] = values[i + 1];
    }

    const executorId = await environmentService.startWeather(name, scriptParameters);
    return { name, executorId, started: executorId !== null };
  }
}
