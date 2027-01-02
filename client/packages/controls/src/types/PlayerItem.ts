/**
 * An item as the player sees it, a stack or a unique one with its own condition.
 * Counterpart of PlayerItemDto in world-control.
 */
export interface PlayerItem {
  itemId: string;
  title: string;
  itemType?: string;
  texture?: string;
  description?: string;
  amount: number;
  /** All pieces are the same and only counted, otherwise every piece is an item of its own */
  stacked: boolean;
  /** Groups of slots where it can be worn */
  wearableSlots?: string[];
  /** Whether it needs both hands of a pair */
  twoHanded: boolean;
  /** Whether it can be assigned to a shortcut */
  shortcut: boolean;
  /** 1 = new, 0 = broken, missing if it does not wear out */
  condition?: number;
  /** What it does in its current condition */
  values: PlayerItemValues;
}

/** Counterpart of DamageType on the server */
export type DamageType = 'physical' | 'magical' | 'heat' | 'cold' | 'lightning';

/** Effect of a hit, chance from 0 to 1 */
export interface HitEffect {
  /** e.g. paralyze.move or physical.defense */
  stat: string;
  value: number;
  seconds: number;
  chance: number;
}

export interface PlayerItemValues {
  damage?: Partial<Record<DamageType, number>>;
  accuracy?: number;
  critChance?: number;
  /** A target that is nearer cannot be hit */
  rangeMin?: number;
  range?: number;
  /** Share of the hit chance that is lost at the full range */
  rangeFalloff?: number;
  /** Everybody around the target is hit */
  areaRadius?: number;
  /** Seconds until the area is hit */
  areaDelay?: number;
  /** Seconds the area is hit again and again */
  areaDuration?: number;
  /** Seconds between two hits of such an area */
  areaInterval?: number;
  defense?: Partial<Record<DamageType, number>>;
  evasion?: number;
  /** Share of the damage over time that is taken away, by its type, e.g. poison */
  resistances?: Record<string, number>;
  /** What a hit may do to the one who is hit besides the damage */
  hitEffects?: HitEffect[];
  /** Share that is added to the whole damage */
  damagePercent?: Partial<Record<DamageType, number>>;
  /** Added to the maximum of a vital value, by its type, e.g. health */
  maxVitals?: Record<string, number>;
  /** Whether the user looks like somebody else as long as it works */
  shape?: boolean;
  /** What every use takes from the vital values, by their type, e.g. adrenaline */
  costs?: Record<string, number>;
  /** How long it works after it has been used, missing if it works while it is worn */
  seconds?: number;
}

/** Whether it is the id of a unique item, counterpart of ItemIds.isInstance on the server */
export const isUniqueItemId = (itemId: string): boolean => itemId.includes('~');

const WARN_BELOW = 0.5;
const CRITICAL_BELOW = 0.2;

export const conditionPercent = (condition: number): number =>
  condition > 0 ? Math.max(1, Math.round(condition * 100)) : 0;

export const conditionTextClass = (condition: number): string => {
  if (condition < CRITICAL_BELOW) return 'text-red-400';
  return condition < WARN_BELOW ? 'text-yellow-400' : 'text-green-400';
};

export const conditionBarClass = (condition: number): string => {
  if (condition < CRITICAL_BELOW) return 'bg-red-500';
  return condition < WARN_BELOW ? 'bg-yellow-500' : 'bg-green-500';
};

/** The worn item that the item would compete with, one with the same kind of values first */
export const findWornCounterpart = (item: PlayerItem, wornItems: PlayerItem[]): PlayerItem | undefined => {
  const candidates = wornItems.filter(
    worn => worn.itemId !== item.itemId && worn.wearableSlots?.some(slot => item.wearableSlots?.includes(slot))
  );
  const keys = Object.keys(item.values) as Array<keyof PlayerItemValues>;
  return candidates.find(worn => keys.some(key => worn.values[key] !== undefined)) ?? candidates[0];
};
