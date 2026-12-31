/**
 * WeatherSpeedService - bad weather slows down who is outside
 */

import type { AppContext } from '../AppContext';
import { ModifierService } from './ModifierService';
import { getStateSpeed } from './physics/MovementResolver';
import type { PhysicsEntity } from './physics/types';
import type { PlayerService } from './PlayerService';
import { createAllStackModifiers } from './StackModifierCreator';
import { WeatherSpeedService } from './WeatherSpeedService';

const NORMAL_SPEED = 5;

describe('WeatherSpeedService', () => {
  let player: PhysicsEntity;
  let service: WeatherSpeedService;

  beforeEach(() => {
    jest.useFakeTimers();
    player = {
      movementMode: 'walk',
      effectiveSpeed: NORMAL_SPEED,
      position: { x: 0.5, y: 64, z: 0.5 },
    } as unknown as PhysicsEntity;
    // A roof at x = 10, a flower above the head at x = 20
    const getBlockAt = (x: number, y: number) =>
      y === 68 && (x === 10 || x === 20) ? { currentModifier: { physics: { solid: x === 10 } } } : undefined;
    const appContext = {
      services: {
        modifier: new ModifierService(),
        chunk: { getBlockAt },
      },
    } as unknown as AppContext;
    // Like at the start of the client: the player comes after the stacks
    createAllStackModifiers(appContext);
    appContext.services.player = { getPlayerEntity: () => player } as unknown as PlayerService;
    service = new WeatherSpeedService(appContext);
  });

  afterEach(() => {
    service.dispose();
    jest.useRealTimers();
  });

  const walkTo = (x: number) => {
    player.position.x = x + 0.5;
    jest.advanceTimersByTime(1000);
  };

  it('slows down until the weather ends', () => {
    service.setFactor(0.8);
    expect(getStateSpeed(player)).toBeCloseTo(4);

    service.setFactor(0.5);
    expect(getStateSpeed(player)).toBeCloseTo(2.5);

    service.setFactor(1);
    expect(getStateSpeed(player)).toBe(NORMAL_SPEED);
  });

  it('does not slow down under a roof', () => {
    service.setFactor(0.8);

    walkTo(10);
    expect(getStateSpeed(player)).toBe(NORMAL_SPEED);

    walkTo(20);
    expect(getStateSpeed(player)).toBeCloseTo(4);
  });

  it.each([
    ['sprint', 4],
    ['crouch', 4],
    ['swim', NORMAL_SPEED],
    ['fly', NORMAL_SPEED],
  ] as const)('counts on foot only: %s', (mode, expected) => {
    service.setFactor(0.8);
    player.movementMode = mode;
    expect(getStateSpeed(player)).toBeCloseTo(expected);
  });
});
