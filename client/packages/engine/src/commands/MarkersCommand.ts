/**
 * MarkersCommand - Replaces the markers of a group in the compass
 *
 * Usage: markers <group> <markers as JSON array>
 * An empty array removes the group.
 */

import { CommandHandler } from './CommandHandler';
import { toString, type MapMarker } from '@nimbus/shared';
import type { AppContext } from '../AppContext';

export class MarkersCommand extends CommandHandler {
  constructor(private readonly appContext: AppContext) {
    super();
  }

  name(): string {
    return 'markers';
  }

  description(): string {
    return 'Shows markers in the compass, replaces those of the group (markers <group> <json>)';
  }

  execute(parameters: any[]): any {
    if (parameters.length !== 2) {
      return { error: 'Invalid arguments, a group and its markers are needed' };
    }

    let markers: MapMarker[];
    try {
      markers = JSON.parse(toString(parameters[1]));
    } catch {
      return { error: 'Markers are no valid JSON' };
    }
    if (!Array.isArray(markers)) {
      return { error: 'Markers have to be an array' };
    }

    const group = toString(parameters[0]);
    this.appContext.mapMarkers.set(group, markers);
    // Takes them from the context if it is created later
    this.appContext.services.compass?.setMarkers(group, markers);
    return `Markers of ${group} shown: ${markers.length}`;
  }
}
