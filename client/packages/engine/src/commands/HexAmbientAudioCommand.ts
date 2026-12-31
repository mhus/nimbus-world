/**
 * HexAmbientAudioCommand - Background sound of the hex the player is in
 */

import { getLogger } from '@nimbus/shared';
import { CommandHandler } from './CommandHandler';
import type { AppContext } from '../AppContext';
import { StackName } from '../services/ModifierService';
import type { Modifier } from '../services/ModifierService';

const logger = getLogger('HexAmbientAudioCommand');

/** Lowest priority, everything else like the music of a script or the splash screen replaces it. */
const PRIORITY = 200;

/**
 * Hex ambient audio command, sent by the server when the player enters a hex
 *
 * Usage:
 *   /hexAmbientAudio r:audio/ambient/forest.ogg?loop&volume=0.5
 *   /hexAmbientAudio ""   - Stop it
 */
export class HexAmbientAudioCommand extends CommandHandler {
  private modifier?: Modifier<string>;

  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'hexAmbientAudio';
  }

  description(): string {
    return 'Set the background sound of the hex (/hexAmbientAudio <path>[?loop&volume=0.5])';
  }

  async execute(parameters: any[]): Promise<any> {
    const stack = this.appContext.services.modifier?.getModifierStack<string>(StackName.AMBIENT_AUDIO);
    if (!stack) {
      logger.error('Ambient audio stack not available');
      return { error: 'Ambient audio stack not available' };
    }
    const path = String(parameters[0] ?? '').trim();
    this.modifier ??= stack.addModifier('', PRIORITY);
    this.modifier.setValue(path);
    this.modifier.setEnabled(path !== '');
    return { status: path === '' ? 'cleared' : 'set', path };
  }
}
