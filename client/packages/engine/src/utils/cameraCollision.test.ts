import { Vector3 } from '@babylonjs/core';
import { getFreeDistance, GetSolidTop } from './cameraCollision';

const START = new Vector3(0.5, 1.5, 0.5);
const BACK = new Vector3(0, 0, -1);

/** Full blocks wherever the condition is true */
const blocks =
  (isSolid: (x: number, y: number, z: number) => boolean): GetSolidTop =>
  (x, y, z) =>
    isSolid(x, y, z) ? y + 1 : undefined;

describe('getFreeDistance', () => {
  it('leaves the camera alone if nothing is in the way', () => {
    expect(getFreeDistance(START, BACK, 5, blocks(() => false))).toBe(5);
  });

  it('stops in front of a wall', () => {
    const free = getFreeDistance(START, BACK, 5, blocks((_x, _y, z) => z === -3));
    // The wall ends at z -2, the camera keeps 0.2 blocks distance
    expect(free).toBeLessThanOrEqual(2.3);
    expect(free).toBeGreaterThan(2.28);
  });

  it('does not pass a corner that only its edge would touch', () => {
    const free = getFreeDistance(new Vector3(0.9, 1.5, 0.5), BACK, 5, blocks((x, _y, z) => x === 1 && z === -2));
    expect(free).toBeLessThan(1.5);
  });

  it('stays above the ground when it looks up', () => {
    const down = new Vector3(0, -1, -1).normalize();
    const free = getFreeDistance(START, down, 5, blocks((_x, y) => y < 0));
    expect(START.y + down.y * free).toBeGreaterThanOrEqual(0.2);
  });

  it('stays above ground that is raised above its block', () => {
    const down = new Vector3(0, -1, -1).normalize();
    const free = getFreeDistance(START, down, 5, (_x, y) => (y < 0 ? y + 1.46 : undefined));
    expect(START.y + down.y * free).toBeGreaterThanOrEqual(0.66);
  });

  it('does not move at all if the start is in a block', () => {
    expect(getFreeDistance(START, BACK, 5, blocks(() => true))).toBe(0);
  });
});
