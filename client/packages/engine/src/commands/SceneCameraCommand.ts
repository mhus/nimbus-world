/**
 * SceneCameraCommand - Shows a scene with its own camera, sent by world-life
 *
 * Usage: sceneCamera <json>, see SceneCameraData
 */

import { ExceptionHandler, toString } from '@nimbus/shared';
import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';
import type { SceneCameraData } from '../services/SceneCameraService';

export class SceneCameraCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'sceneCamera';
  }

  description(): string {
    return 'Shows a scene with its own camera (sceneCamera <json>)';
  }

  execute(parameters: any[]): any {
    try {
      const data = JSON.parse(toString(parameters[0])) as SceneCameraData;
      return { shown: this.appContext.services.sceneCamera?.start(data) ?? false };
    } catch (error) {
      ExceptionHandler.handle(error, 'SceneCameraCommand.execute');
      return { error: 'Invalid arguments' };
    }
  }
}
