import { Vector3 } from '@babylonjs/core';
import type { Color4, ParticleSystem } from '@babylonjs/core';

/** How many particles may lie on top of each other until the beam loses its color */
const MAX_OVERLAP = 1.2;

/**
 * Point on a path between its corners.
 *
 * @param progress 0 is the start, 1 the end
 */
export function pointOnPath(path: Vector3[], progress: number): Vector3 {
  const position = Math.min(Math.max(progress, 0), 1) * (path.length - 1);
  const index = Math.min(Math.floor(position), path.length - 2);
  return index < 0 ? path[0].clone() : Vector3.Lerp(path[index], path[index + 1], position - index);
}

/**
 * Alpha factor of the particles of a beam. They are added up, a short beam with many particles would be plain white.
 */
export function getBeamAlpha(ps: ParticleSystem, path: Vector3[], particleCount: number): number {
  const length = Vector3.Distance(path[0], path[path.length - 1]);
  const size = (ps.minSize + ps.maxSize) / 2;
  const overlap = (particleCount * size) / Math.max(length, size);
  return Math.min(1, MAX_OVERLAP / overlap);
}

/** Color of a particle, only the alpha changes while it lives */
export function setBeamColor(particleColor: Color4, color: Color4, alpha: number): void {
  particleColor.set(color.r, color.g, color.b, color.a * alpha);
}
