/**
 * Movement of the player who uses an item.
 */

import { ENTITY_POSES } from '@nimbus/shared';

/** Poses of items that are no poses of the entity models. Undefined = known, but there is no animation for it. */
const ITEM_POSES: Record<string, ENTITY_POSES | undefined> = {
  sword: ENTITY_POSES.ATTACK,
  bow: ENTITY_POSES.ATTACK,
  cast: ENTITY_POSES.ATTACK,
  use: undefined,
  hold: undefined,
  eat: undefined,
  drink: undefined,
};

/** Movement of a strike with the bare hand */
export const FIST_POSE = ENTITY_POSES.ATTACK;

/**
 * @param pose pose of an item, e.g. sword, or the name of an entity pose, e.g. wave
 * @returns undefined if the player does not move
 */
export function getUsePose(pose: string | undefined): ENTITY_POSES | undefined {
  if (!pose) return undefined;
  if (pose.toLowerCase() in ITEM_POSES) return ITEM_POSES[pose.toLowerCase()];
  return ENTITY_POSES[pose.toUpperCase() as keyof typeof ENTITY_POSES];
}
