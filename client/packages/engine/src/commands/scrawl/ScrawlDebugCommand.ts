/**
 * ScrawlDebugCommand - Record scrawl scripts or run them step by step
 */

import { CommandHandler } from '../CommandHandler';
import type { AppContext } from '../../AppContext';

const USAGE =
  'scrawlDebug <on|trace> [part of the script id] | step [executorId] | continue | log | status | reload | off';

export class ScrawlDebugCommand extends CommandHandler {
  constructor(private appContext: AppContext) {
    super();
  }

  name(): string {
    return 'scrawlDebug';
  }

  description(): string {
    return `Record scrawl scripts or run them step by step (${USAGE})`;
  }

  async execute(args: any[]): Promise<any> {
    const scrawlService = this.appContext.services.scrawl;
    if (!scrawlService) {
      throw new Error('ScrawlService not available');
    }

    const scrawlDebugger = scrawlService.getDebugger();
    const [action = 'status', value] = args;

    switch (action) {
      case 'on':
        scrawlDebugger.start('step', value);
        return scrawlDebugger.getStatus();
      case 'trace':
        scrawlDebugger.start('trace', value);
        return scrawlDebugger.getStatus();
      case 'off':
        scrawlDebugger.start('off');
        return scrawlDebugger.getStatus();
      case 'step':
        return scrawlDebugger.step(value) ?? 'No step is waiting';
      case 'continue':
        return `${scrawlDebugger.continue()} steps released`;
      case 'log':
        return scrawlDebugger.getEntries();
      case 'status':
        return scrawlDebugger.getStatus();
      case 'reload':
        return `${scrawlService.clearScripts()} scripts removed from the cache`;
      default:
        throw new Error(`Usage: ${USAGE}`);
    }
  }
}
