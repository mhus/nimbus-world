/**
 * QuestsCommand - Replaces the quests shown at the top right
 *
 * Usage: quests [<title> <target>]...
 * The first one is the active quest. Without parameters no quest is shown.
 */

import { CommandHandler } from './CommandHandler';
import { toString } from '@nimbus/shared';
import type { AppContext } from '../AppContext';

export class QuestsCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'quests';
  }

  description(): string {
    return 'Shows quests, replaces the shown ones (quests [<title> <target>]...)';
  }

  execute(parameters: any[]): any {
    const notificationService = this.appContext.services.notification;
    if (!notificationService) {
      return { error: 'NotificationService not available' };
    }
    if (parameters.length % 2 !== 0) {
      return { error: 'Invalid arguments, each quest needs a title and a target' };
    }

    const quests: Array<{ title: string; target: string }> = [];
    for (let i = 0; i < parameters.length; i += 2) {
      quests.push({ title: toString(parameters[i]), target: toString(parameters[i + 1]) });
    }
    notificationService.showQuests(quests);
    return `Quests shown: ${quests.length}`;
  }
}
