/**
 * EntitySayCommand - An entity says something, shown in a bubble above it
 *
 * Usage: entitySay <entityId> <seconds> <text>
 */

import { getLogger, i18n, toNumber, toString } from '@nimbus/shared';
import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';

const logger = getLogger('EntitySayCommand');

export class EntitySayCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'entitySay';
  }

  description(): string {
    return 'Shows a speech bubble above an entity (entitySay <entityId> <seconds> <text>)';
  }

  execute(parameters: any[]): any {
    const seconds = toNumber(parameters[1]);
    const text = i18n(parameters.slice(2).join(' '));
    if (parameters.length < 3 || !(seconds > 0) || !text) {
      logger.error('Usage: entitySay <entityId> <seconds> <text>');
      return { error: 'Invalid arguments' };
    }
    const entityId = toString(parameters[0]);
    const shown = this.appContext.services.entity?.say(entityId, text, seconds) ?? false;
    return { entityId, shown };
  }
}
