/**
 * Where the camera of a scene is at a point in time
 */

/** Angles in radians, the pitch is positive downwards */
export interface CameraView {
  x: number;
  y: number;
  z: number;
  yaw: number;
  pitch: number;
}

/** A shot of world-life (SceneCamera.Shot). Without a place it is the view of the player. */
export interface SceneShot {
  /** Milliseconds after the beginning */
  at: number;
  /** Time to glide there, undefined = at once */
  seconds?: number;
  x?: number;
  y?: number;
  z?: number;
  /** Entity to look at */
  lookAt?: string;
  /** Degrees, if there is no entity */
  yaw?: number;
  pitch?: number;
}

/** Point an entity is looked at, undefined if it is not here */
export type FindTarget = (entityId: string) => { x: number; y: number; z: number } | undefined;

/**
 * The client lets health grow on its own between the whole numbers of the server. When the next one arrives it may drop
 * by less than a point, that is no hit.
 */
export function isHit(healthBefore: number, health: number): boolean {
  return healthBefore - health >= 1;
}

const RADIANS = Math.PI / 180;

/**
 * @param time Milliseconds after the beginning
 * @param player View of the player, the first shot glides from there
 * @returns undefined while the player looks with the own eyes
 */
export function sceneViewAt(
  shots: SceneShot[],
  time: number,
  player: CameraView,
  findTarget: FindTarget
): CameraView | undefined {
  let index = -1;
  while (index + 1 < shots.length && shots[index + 1].at <= time) index++;
  if (index < 0) return undefined;
  const shot = shots[index];
  const isBack = shot.x === undefined;
  return isBack && time >= shot.at + duration(shot) ? undefined : viewOf(shots, index, time, player, findTarget);
}

function viewOf(
  shots: SceneShot[],
  index: number,
  time: number,
  player: CameraView,
  findTarget: FindTarget
): CameraView {
  if (index < 0) return player;
  const shot = shots[index];
  const progress = duration(shot) === 0 ? 1 : Math.min(1, (time - shot.at) / duration(shot));
  // The one before may not be finished, it stops where it is
  const before = progress < 1 || shot.lookAt ? viewOf(shots, index - 1, shot.at, player, findTarget) : player;
  const view = targetOf(shot, player, before, findTarget);
  return progress < 1 ? blend(before, view, progress * progress * (3 - 2 * progress)) : view;
}

function duration(shot: SceneShot): number {
  return (shot.seconds ?? 0) * 1000;
}

function targetOf(shot: SceneShot, player: CameraView, before: CameraView, findTarget: FindTarget): CameraView {
  if (shot.x === undefined || shot.y === undefined || shot.z === undefined) return player;
  const { x, y, z } = shot;
  if (!shot.lookAt) {
    return { x, y, z, yaw: (shot.yaw ?? 0) * RADIANS, pitch: (shot.pitch ?? 0) * RADIANS };
  }
  const target = findTarget(shot.lookAt);
  if (!target) return { x, y, z, yaw: before.yaw, pitch: before.pitch };
  const dx = target.x - x;
  const dz = target.z - z;
  return { x, y, z, yaw: Math.atan2(dx, dz), pitch: Math.atan2(y - target.y, Math.hypot(dx, dz)) };
}

function blend(from: CameraView, to: CameraView, part: number): CameraView {
  const mix = (a: number, b: number) => a + (b - a) * part;
  const turn = to.yaw - from.yaw;
  // The shorter way round
  const shortTurn = Math.atan2(Math.sin(turn), Math.cos(turn));
  return {
    x: mix(from.x, to.x),
    y: mix(from.y, to.y),
    z: mix(from.z, to.z),
    yaw: from.yaw + shortTurn * part,
    pitch: mix(from.pitch, to.pitch),
  };
}
