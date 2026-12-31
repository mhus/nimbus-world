import { LightCascade, LightLayer, parseHexColor } from './LightCascade';
import { ModifierService, StackName } from './ModifierService';

describe('LightCascade', () => {
  let modifierService: ModifierService;
  let cascade: LightCascade;

  beforeEach(() => {
    modifierService = new ModifierService();
    const stacks: [StackName, number | string][] = [
      [StackName.AMBIENT_LIGHT_INTENSITY, 0.85],
      [StackName.AMBIENT_LIGHT_INTENSITY_MULTIPLIER, 1],
      [StackName.AMBIENT_LIGHT_COLOR, '#ffffff'],
      [StackName.AMBIENT_LIGHT_TINT, '#ffffff'],
      [StackName.SUN_LIGHT_INTENSITY, 0.8],
      [StackName.SUN_LIGHT_INTENSITY_MULTIPLIER, 1],
      [StackName.SUN_LIGHT_COLOR, '#ffffff'],
      [StackName.SUN_LIGHT_TINT, '#ffffff'],
      [StackName.SKY_COLOR, '#0000ff'],
      [StackName.SKY_TINT, '#ffffff'],
      [StackName.SKY_COVER, 0],
    ];
    stacks.forEach(([name, value]) => modifierService.createModifierStack(name, value, () => {}));
    cascade = new LightCascade(modifierService);
  });

  it('uses the base without layers', () => {
    const light = cascade.calculate(0.15);

    expect(light.ambientIntensity).toBeCloseTo(0.85);
    expect(light.sunIntensity).toBeCloseTo(0.8);
    expect(light.sunColor).toEqual([1, 1, 1]);
  });

  it('dims day and night with the same weather', () => {
    cascade.setLayer(StackName.SUN_LIGHT_INTENSITY_MULTIPLIER, LightLayer.WEATHER, 0.3);

    cascade.setLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.DAYTIME, 1);
    expect(cascade.calculate(0.15).sunIntensity).toBeCloseTo(0.3);

    cascade.setLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.DAYTIME, 0.05);
    expect(cascade.calculate(0.15).sunIntensity).toBeCloseTo(0.015);
  });

  it('shows the layer below when a layer is removed', () => {
    cascade.setLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.DAYTIME, 0.4);
    cascade.setLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.SUN, 0.9);
    cascade.setLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.STATIC_SUN, 0.1);
    expect(cascade.calculate(0).sunIntensity).toBeCloseTo(0.9);

    cascade.removeLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.SUN);
    expect(cascade.calculate(0).sunIntensity).toBeCloseTo(0.4);

    cascade.removeLayer(StackName.SUN_LIGHT_INTENSITY, LightLayer.DAYTIME);
    expect(cascade.calculate(0).sunIntensity).toBeCloseTo(0.1);
  });

  it('keeps a minimum of ambient light but never adds some', () => {
    cascade.setLayer(StackName.AMBIENT_LIGHT_INTENSITY_MULTIPLIER, LightLayer.WEATHER, 0.1);
    expect(cascade.calculate(0.15).ambientIntensity).toBeCloseTo(0.15);

    cascade.setLayer(StackName.AMBIENT_LIGHT_INTENSITY, LightLayer.DAYTIME, 0.05);
    expect(cascade.calculate(0.15).ambientIntensity).toBeCloseTo(0.05);
  });

  it('multiplies color and tint', () => {
    cascade.setLayer(StackName.AMBIENT_LIGHT_COLOR, LightLayer.DAYTIME, '#0000ff');
    cascade.setLayer(StackName.AMBIENT_LIGHT_TINT, LightLayer.WEATHER, '#ff0080');

    const [red, green, blue] = cascade.calculate(0).ambientColor;

    expect(red).toBe(0);
    expect(green).toBe(0);
    expect(blue).toBeCloseTo(0.5, 2);
  });

  it('covers the sky of the daytime with gray', () => {
    expect(cascade.calculate(0).skyColor).toEqual([0, 0, 1]);

    cascade.setLayer(StackName.SKY_COVER, LightLayer.WEATHER, 1);
    const [red, green, blue] = cascade.calculate(0).skyColor;
    expect(red).toBeCloseTo(0.11);
    expect(green).toBeCloseTo(0.11);
    expect(blue).toBeCloseTo(0.11);

    cascade.setLayer(StackName.SKY_TINT, LightLayer.WEATHER, '#ff0000');
    expect(cascade.calculate(0).skyColor[0]).toBeCloseTo(0.11);
    expect(cascade.calculate(0).skyColor[2]).toBe(0);
  });

  it('uses the base of the world', () => {
    cascade.setBase(StackName.SKY_COLOR, '#ff0000');

    expect(cascade.calculate(0).skyColor).toEqual([1, 0, 0]);
  });

  it('reads a wrong color as white', () => {
    expect(parseHexColor('red')).toEqual([1, 1, 1]);
  });
});
