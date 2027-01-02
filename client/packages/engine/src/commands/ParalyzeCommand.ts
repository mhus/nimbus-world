/**
 * ParalyzeCommand - What the player cannot do at the moment
 *
 * The server sends it when an effect starts or ends.
 *
 * Usage:
 * - /paralyze <move> <fight> - true = the player cannot move / cannot fight
 */

import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';

export class ParalyzeCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'paralyze';
  }

  description(): string {
    return 'Keep the player from moving or fighting: paralyze <move> <fight>';
  }

  async execute(parameters: any[]): Promise<any> {
    const playerService = this.appContext.services.player;
    if (!playerService) return 'Error: PlayerService not available';
    if (parameters.length < 2) return 'Usage: paralyze <move: true|false> <fight: true|false>';

    const [move, fight] = parameters.map((parameter) => String(parameter) === 'true');
    playerService.setParalysis({ move, fight });
    return `Paralysis: move=${move}, fight=${fight}`;
  }
}
