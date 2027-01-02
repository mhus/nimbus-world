/** Targets that are too close to the figure to be in the middle of the screen in third-person view */

/** Half of the angle in front of the figure */
const FRONT_COSINE = Math.cos(Math.PI / 4);
/** Who stands that close is hit wherever it is in front of the figure */
const TOUCHING = 1;
/** Difference of the height in blocks */
const MAX_HEIGHT_DIFFERENCE = 2.5;

interface Point {
  x: number;
  y: number;
  z: number;
}

/**
 * The nearest one of the candidates that stands in front of the figure
 *
 * @param figure Position of the figure
 * @param yaw Direction the figure looks to in radians, 0 = north (z+)
 * @param reach Maximum distance on the ground
 */
export function findCloseTarget<T extends { currentPosition: Point }>(
  figure: Point,
  yaw: number,
  reach: number,
  candidates: Iterable<T>
): T | null {
  let nearest: T | null = null;
  let nearestDistance = Infinity;
  for (const candidate of candidates) {
    const { x, y, z } = candidate.currentPosition;
    const dx = x - figure.x;
    const dz = z - figure.z;
    const distance = Math.hypot(dx, dz);
    if (distance > reach || distance >= nearestDistance || Math.abs(y - figure.y) > MAX_HEIGHT_DIFFERENCE) continue;

    const ahead = dx * Math.sin(yaw) + dz * Math.cos(yaw);
    if (ahead < (distance <= TOUCHING ? 0 : distance * FRONT_COSINE)) continue;
    nearest = candidate;
    nearestDistance = distance;
  }
  return nearest;
}
