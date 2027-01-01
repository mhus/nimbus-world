/**
 * ItemConditionCommand - The condition of an item of the player has changed.
 *
 * Sent by world-player when an item has worn out or was repaired.
 */

import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';

export class ItemConditionCommand extends CommandHandler {
  constructor(private appContext: AppContext) {
    super();
  }

  name(): string {
    return 'itemCondition';
  }

  description(): string {
    return 'Set the condition of an item: itemCondition <itemId> <condition 0..1>';
  }

  execute(parameters: any[]): string {
    const [itemId, value] = parameters;
    const condition = Number(value);
    if (!itemId || !Number.isFinite(condition)) {
      return 'Usage: itemCondition <itemId> <condition 0..1>';
    }

    this.appContext.services.item?.setCondition(String(itemId), condition);
    this.appContext.services.notification?.updateItemCondition(String(itemId), condition);
    return `Condition of ${itemId} is ${condition}`;
  }
}
