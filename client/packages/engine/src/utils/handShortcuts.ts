/**
 * Resolves the shortcuts of the hands to the items they use and knows what has to be held, counterpart of Hands on the server.
 */

import type { PlayerBackpack, ShortcutDefinition } from '@nimbus/shared';

const FIST_ICON = 'n:textures/hands/fist.png';

/** What the hands need to know about an item */
export interface HandItem {
  name?: string;
  title?: string;
  texture?: string;
  parameters?: Record<string, string>;
}

type ItemLoader = (itemId: string) => Promise<HandItem | null>;

export const isHandShortcut = (type?: string): boolean => type === 'left_hand' || type === 'right_hand';

/** Whether the item can only be used when a hand holds it. Others, e.g. a flask, are used out of the backpack. */
export function needsHand(item: HandItem | null | undefined): boolean {
  return item?.parameters?.wearingSlot === 'HAND';
}

/**
 * Whether it takes a fight to use this, a paralyzed player cannot do it: hands and what is in them, and everything that is
 * aimed at a distance. A potion can still be drunk.
 *
 * @param item null = fist
 */
export function isForFighting(item: HandItem | null | undefined): boolean {
  return !item || needsHand(item) || item.parameters?.range !== undefined;
}

/** Whether one of the hands in use holds the item */
export function isHeld(itemId: string, backpack: PlayerBackpack | null | undefined): boolean {
  const worn = (backpack?.wearingItemIds ?? {}) as Record<string, string | undefined>;
  const pair = backpack?.activeHandPair === 2 ? 2 : 1;
  return worn[`LEFT_HAND_${pair}`] === itemId || worn[`RIGHT_HAND_${pair}`] === itemId;
}

/** The item in a hand of the active pair, a two-handed one is used by both hands */
async function itemInHand(
  type: string,
  backpack: PlayerBackpack | null | undefined,
  loadItem: ItemLoader
): Promise<{ itemId: string; item: HandItem | null } | null> {
  const worn = (backpack?.wearingItemIds ?? {}) as Record<string, string | undefined>;
  const pair = backpack?.activeHandPair === 2 ? 2 : 1;
  const [side, otherSide] = type === 'left_hand' ? ['LEFT', 'RIGHT'] : ['RIGHT', 'LEFT'];

  const itemId = worn[`${side}_HAND_${pair}`];
  if (itemId) {
    return { itemId, item: await loadItem(itemId) };
  }
  const otherItemId = worn[`${otherSide}_HAND_${pair}`];
  if (!otherItemId) return null;
  const otherItem = await loadItem(otherItemId);
  return otherItem?.parameters?.twoHanded === 'true' ? { itemId: otherItemId, item: otherItem } : null;
}

/** Load the items of both pairs, so that switching the hands does not wait for them */
function preloadHands(backpack: PlayerBackpack | null | undefined, loadItem: ItemLoader): void {
  for (const [slot, itemId] of Object.entries(backpack?.wearingItemIds ?? {})) {
    if (itemId && /_HAND_[12]$/.test(slot)) {
      // one that fails is loaded again when its hand is used
      loadItem(itemId as string).catch(() => undefined);
    }
  }
}

/**
 * Replace the shortcuts of the hands by copies that know their item, an empty hand is a fist.
 *
 * @returns new shortcuts, the given ones are not changed
 */
export async function resolveHandShortcuts(
  shortcuts: Record<string, ShortcutDefinition>,
  backpack: PlayerBackpack | null | undefined,
  loadItem: ItemLoader
): Promise<Record<string, ShortcutDefinition>> {
  preloadHands(backpack, loadItem);
  const resolved = await Promise.all(
    Object.entries(shortcuts).map(async ([key, shortcut]): Promise<[string, ShortcutDefinition]> => {
      if (!shortcut || !isHandShortcut(shortcut.type)) return [key, shortcut];
      const held = await itemInHand(shortcut.type, backpack, loadItem);
      if (!held) return [key, { ...shortcut, itemId: undefined, iconPath: FIST_ICON }];
      return [
        key,
        {
          ...shortcut,
          itemId: held.itemId,
          iconPath: held.item?.texture ?? shortcut.iconPath,
          name: held.item?.title || held.item?.name || shortcut.name,
        },
      ];
    })
  );
  return Object.fromEntries(resolved);
}
