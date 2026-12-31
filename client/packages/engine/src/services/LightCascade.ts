/**
 * LightCascade - The light of the scene as a cascade of modifier stacks
 *
 * Every light value has two stacks:
 * - the light itself (intensity, color): base, daytime, commands or the moving sun
 * - what covers it (multiplier, tint): the weather
 *
 * In each stack the layer with the lowest priority value wins, if it is removed the next one shows
 * up again. Both are multiplied: rain dims the day as well as the night and never replaces them.
 */

import { StackName, type Modifier, type ModifierService } from './ModifierService';

/**
 * Priorities of the layers, a lower value wins.
 * Scripts use the same values with the command setStackModifier.
 */
export enum LightLayer {
  /** Weather scripts */
  WEATHER = 50,
  /** Sun that moves with the world time */
  SUN = 60,
  /** Commands that set a value directly, e.g. ambientLightIntensity */
  COMMAND = 70,
  /** Daytime scripts */
  DAYTIME = 80,
  /** Sun that stands still */
  STATIC_SUN = 90,
}

/** Red, green and blue (0-1) */
export type RgbTuple = [number, number, number];

/** The resulting light of all layers */
export interface LightValues {
  ambientIntensity: number;
  ambientColor: RgbTuple;
  sunIntensity: number;
  sunColor: RgbTuple;
}

/**
 * Parse a color like #ff8800
 * @returns The color or white if the text is not a color
 */
export function parseHexColor(hex: string): RgbTuple {
  if (!/^#[0-9a-f]{6}$/i.test(hex)) {
    return [1, 1, 1];
  }
  const channel = (index: number) => parseInt(hex.substring(index, index + 2), 16) / 255;
  return [channel(1), channel(3), channel(5)];
}

export class LightCascade {
  private readonly layers = new Map<string, Modifier<any>>();

  constructor(private readonly modifierService: ModifierService) {}

  /**
   * Set the value of a layer
   */
  setLayer<T extends number | string>(stackName: StackName, layer: LightLayer, value: T): void {
    const key = `${stackName}:${layer}`;
    const modifier = this.layers.get(key);
    if (modifier) {
      modifier.setValue(value);
      return;
    }
    this.layers.set(key, this.modifierService.addModifier<T>(stackName, { value, prio: layer }));
  }

  /**
   * Remove a layer, the one below shows up again
   */
  removeLayer(stackName: StackName, layer: LightLayer): void {
    const key = `${stackName}:${layer}`;
    this.layers.get(key)?.close();
    this.layers.delete(key);
  }

  /**
   * Current value of a stack
   */
  getValue<T extends number | string>(stackName: StackName): T {
    const stack = this.modifierService.getModifierStack<T>(stackName);
    if (!stack) {
      throw new Error(`Light stack '${stackName}' does not exist`);
    }
    return stack.getValue();
  }

  /**
   * Calculate the light of all layers
   * @param minAmbientIntensity The cover does not dim the ambient light below this value
   */
  calculate(minAmbientIntensity: number): LightValues {
    const ambient = this.getValue<number>(StackName.AMBIENT_LIGHT_INTENSITY);
    const dimmed = ambient * this.getValue<number>(StackName.AMBIENT_LIGHT_INTENSITY_MULTIPLIER);
    return {
      ambientIntensity: Math.max(Math.min(ambient, minAmbientIntensity), dimmed),
      ambientColor: this.tinted(StackName.AMBIENT_LIGHT_COLOR, StackName.AMBIENT_LIGHT_TINT),
      sunIntensity:
        this.getValue<number>(StackName.SUN_LIGHT_INTENSITY) *
        this.getValue<number>(StackName.SUN_LIGHT_INTENSITY_MULTIPLIER),
      sunColor: this.tinted(StackName.SUN_LIGHT_COLOR, StackName.SUN_LIGHT_TINT),
    };
  }

  private tinted(colorStack: StackName, tintStack: StackName): RgbTuple {
    const color = parseHexColor(this.getValue<string>(colorStack));
    const tint = parseHexColor(this.getValue<string>(tintStack));
    return [color[0] * tint[0], color[1] * tint[1], color[2] * tint[2]];
  }
}
