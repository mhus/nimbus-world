/**
 * Finds the place of an entity on its pathway at a point in time.
 */

import { ENTITY_POSES, type EntityPathway } from '@nimbus/shared';

export interface PathwayState {
  position: { x: number; y: number; z: number };
  rotation: { y: number; p: number };
  pose: number;
  waypointIndex: number;
  /** Blocks per second */
  velocity: number;
}

/**
 * Normalize pose value from server to numeric ENTITY_POSES.
 * Server may send: numeric (1), numeric string ("1"), or enum name ("WALK").
 */
function normalizePose(pose: unknown): number {
  if (typeof pose === 'number') return pose;
  if (typeof pose === 'string') {
    const num = Number(pose);
    if (!isNaN(num)) return num;
    const enumValue = ENTITY_POSES[pose as keyof typeof ENTITY_POSES];
    if (enumValue !== undefined) return enumValue;
  }
  return ENTITY_POSES.IDLE;
}

/** Turn the shorter way round, from 170 to -170 degrees it is only 20 degrees. */
function interpolateAngle(from: number, to: number, t: number): number {
  const difference = ((((to - from) % 360) + 540) % 360) - 180;
  return from + difference * t;
}

/**
 * @returns the state at this time. It stays at the first waypoint before and at the last one
 * after the pathway, null if there are no waypoints.
 */
export function interpolatePathway(pathway: EntityPathway, currentTime: number): PathwayState | null {
  const waypoints = pathway.waypoints;
  if (waypoints.length === 0) {
    return null;
  }

  const last = waypoints[waypoints.length - 1];
  if (currentTime >= last.timestamp) {
    return {
      position: { x: last.target.x, y: last.target.y, z: last.target.z },
      rotation: { y: last.rotation.y, p: last.rotation.p ?? 0 },
      pose: normalizePose(last.pose ?? pathway.idlePose ?? 0),
      waypointIndex: waypoints.length - 1,
      velocity: 0,
    };
  }

  // Find current waypoint segment
  let index = 0;
  for (let i = 0; i < waypoints.length - 1; i++) {
    if (currentTime >= waypoints[i].timestamp && currentTime < waypoints[i + 1].timestamp) {
      index = i;
      break;
    }
  }

  const from = waypoints[index];
  const to = waypoints[Math.min(index + 1, waypoints.length - 1)];
  const duration = to.timestamp - from.timestamp;
  const t = duration > 0 ? Math.max(0, Math.min(1, (currentTime - from.timestamp) / duration)) : 0;

  const dx = to.target.x - from.target.x;
  const dy = to.target.y - from.target.y;
  const dz = to.target.z - from.target.z;
  const fromPitch = from.rotation.p ?? 0;

  return {
    position: {
      x: from.target.x + dx * t,
      y: from.target.y + dy * t,
      z: from.target.z + dz * t,
    },
    rotation: {
      y: interpolateAngle(from.rotation.y, to.rotation.y, t),
      p: fromPitch + ((to.rotation.p ?? 0) - fromPitch) * t,
    },
    // Use target pose when close to target
    pose: normalizePose((t > 0.5 ? to.pose : from.pose) ?? pathway.idlePose ?? 0),
    waypointIndex: index,
    velocity: duration > 0 ? Math.sqrt(dx * dx + dy * dy + dz * dz) / (duration / 1000) : 0,
  };
}
