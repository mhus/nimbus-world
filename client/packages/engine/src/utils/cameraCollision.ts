/** Collision of the third-person camera with the blocks of the world */
import { Vector3 } from '@babylonjs/core';

/** Half the size of the camera, it keeps that much distance to a wall and does not look through it */
const CAMERA_RADIUS = 0.2;
/** Not longer than the camera is wide, so no block is skipped */
const STEP = 0.25;
/** Halvings of the last step, makes the result exact to less than a hundredth of a block */
const REFINEMENTS = 5;

/** Upper end of the solid block with these integer coordinates, undefined = there is no solid block */
export type GetSolidTop = (x: number, y: number, z: number) => number | undefined;

/** Is there a solid block where the camera would be? */
function collides(x: number, y: number, z: number, getSolidTop: GetSolidTop): boolean {
  const bottom = y - CAMERA_RADIUS;
  for (let bx = Math.floor(x - CAMERA_RADIUS); bx <= Math.floor(x + CAMERA_RADIUS); bx++) {
    // The block below may reach up here, e.g. on a slope
    for (let by = Math.floor(bottom) - 1; by <= Math.floor(y + CAMERA_RADIUS); by++) {
      for (let bz = Math.floor(z - CAMERA_RADIUS); bz <= Math.floor(z + CAMERA_RADIUS); bz++) {
        const top = getSolidTop(bx, by, bz);
        if (top !== undefined && top > bottom) return true;
      }
    }
  }
  return false;
}

/**
 * How far the camera can move before it hits a block
 *
 * @param from Start of the movement
 * @param direction Normalized direction
 * @param distance Wanted distance
 * @param getSolidTop Looks up the blocks of the world
 * @returns between 0 and the wanted distance
 */
export function getFreeDistance(from: Vector3, direction: Vector3, distance: number, getSolidTop: GetSolidTop): number {
  const isFree = (d: number) =>
    !collides(from.x + direction.x * d, from.y + direction.y * d, from.z + direction.z * d, getSolidTop);

  if (!isFree(0)) return 0;
  let free = 0;
  while (free < distance) {
    const next = Math.min(distance, free + STEP);
    if (isFree(next)) {
      free = next;
      continue;
    }
    let blocked = next;
    for (let i = 0; i < REFINEMENTS; i++) {
      const middle = (free + blocked) / 2;
      if (isFree(middle)) free = middle;
      else blocked = middle;
    }
    return free;
  }
  return distance;
}
