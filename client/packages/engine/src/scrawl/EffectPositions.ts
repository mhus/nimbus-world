/**
 * Positions of the subjects of an effect.
 *
 * A subject may be an entity of the client, a player, a block target or the plain object that comes from
 * the server. Entities stand on their position, so an effect needs a point above it.
 */

export interface EffectPosition {
  x: number;
  y: number;
  z: number;
}

/** Height of the hand above the feet */
const HAND_HEIGHT = 1.2;

/** Distance of the hand to the body, in the direction of the target and to the right */
const HAND_FORWARD = 0.6;
const HAND_RIGHT = 0.3;

/** Height of the middle of the body above the feet */
const BODY_HEIGHT = 1.0;

/** Position of a subject: the feet of an entity, the middle of a block */
export function getSubjectPosition(subject: any): EffectPosition | undefined {
  if (!subject) return undefined;
  const position = subject.currentPosition ?? subject.position ?? (subject.x !== undefined ? subject : undefined);
  if (position) {
    return { x: position.x, y: position.y, z: position.z };
  }
  const block = subject.block?.position;
  return block ? { x: block.x + 0.5, y: block.y + 0.5, z: block.z + 0.5 } : undefined;
}

/** Identifier of the entity a subject is, undefined for blocks and places */
export function getSubjectEntityId(subject: any): string | undefined {
  return subject?.entityId ?? subject?.entity?.entityId ?? subject?.id;
}

/** Where an effect hits: the middle of the body of an entity, otherwise the place itself */
export function getHitPosition(target: any): EffectPosition | undefined {
  const position = getSubjectPosition(target);
  if (position && getSubjectEntityId(target)) {
    position.y += BODY_HEIGHT;
  }
  return position;
}

/** Where an effect lies on the ground: the feet of an entity, the top of a block */
export function getGroundPosition(subject: any): EffectPosition | undefined {
  const position = getSubjectPosition(subject);
  if (position && subject.block) {
    position.y = Math.floor(position.y) + 1;
  }
  return position;
}

/** Where an effect starts: the hand of the acting entity, on the side of the target */
export function getHandPosition(source: any, target: any): EffectPosition | undefined {
  const position = getSubjectPosition(source);
  if (!position) return undefined;
  position.y += HAND_HEIGHT;

  const hit = getHitPosition(target);
  const dx = hit ? hit.x - position.x : 0;
  const dz = hit ? hit.z - position.z : 0;
  const distance = Math.hypot(dx, dz);
  if (distance > HAND_FORWARD) {
    const forwardX = dx / distance;
    const forwardZ = dz / distance;
    position.x += forwardX * HAND_FORWARD + forwardZ * HAND_RIGHT;
    position.z += forwardZ * HAND_FORWARD - forwardX * HAND_RIGHT;
  }
  return position;
}
