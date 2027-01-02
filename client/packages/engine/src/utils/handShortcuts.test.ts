import { isForFighting, isHeld, needsHand, resolveHandShortcuts } from './handShortcuts';

const items: Record<string, any> = {
  sword: { title: 'Sword', texture: 'sword.png', parameters: {} },
  bow: { title: 'Bow', texture: 'bow.png', parameters: { twoHanded: 'true' } },
};
const load = async (itemId: string) => items[itemId] ?? null;
const shortcuts: Record<string, any> = {
  click0: { type: 'left_hand', wait: 0 },
  click2: { type: 'right_hand', wait: 0 },
  key1: { type: 'use', itemId: 'apple', wait: 0 },
};
const backpack = (activeHandPair: number | undefined, wearingItemIds: Record<string, string>): any => ({
  itemIds: {},
  wearingItemIds,
  activeHandPair,
});

describe('resolveHandShortcuts', () => {
  const worn = { LEFT_HAND_1: 'sword', RIGHT_HAND_2: 'bow' };

  it('uses the first pair of hands by default and the fist for an empty hand', async () => {
    const result = await resolveHandShortcuts(shortcuts, backpack(undefined, worn), load);

    expect(result.click0).toMatchObject({ itemId: 'sword', iconPath: 'sword.png', name: 'Sword' });
    expect(result.click2.itemId).toBeUndefined();
    expect(result.click2.iconPath).toContain('fist');
    expect(result.key1).toBe(shortcuts.key1);
  });

  it('uses a two-handed item with both hands of the active pair', async () => {
    const result = await resolveHandShortcuts(shortcuts, backpack(2, worn), load);

    expect(result.click0.itemId).toBe('bow');
    expect(result.click2.itemId).toBe('bow');
  });

  it('does not change the given shortcuts', async () => {
    await resolveHandShortcuts(shortcuts, backpack(1, worn), load);

    expect(shortcuts.click0.itemId).toBeUndefined();
  });

  it('loads the items of the other pair in advance, also if one of them fails', async () => {
    const loaded: string[] = [];
    const result = await resolveHandShortcuts(shortcuts, backpack(1, { ...worn, HEAD: 'cap' }), async itemId => {
      loaded.push(itemId);
      if (itemId === 'bow') throw new Error('not reachable');
      return load(itemId);
    });

    expect(loaded).toContain('bow');
    expect(loaded).not.toContain('cap');
    expect(result.click0.itemId).toBe('sword');
  });
});

describe('items for the hands', () => {
  it('have to be held by the active pair', () => {
    const worn = { LEFT_HAND_1: 'sword', RIGHT_HAND_2: 'bow', HEAD: 'cap' };

    expect(isHeld('sword', backpack(1, worn))).toBe(true);
    expect(isHeld('bow', backpack(1, worn))).toBe(false);
    expect(isHeld('bow', backpack(2, worn))).toBe(true);
    expect(isHeld('cap', backpack(1, worn))).toBe(false);
    expect(isHeld('sword', null)).toBe(false);
  });

  it('are those with the hand as their place', () => {
    expect(needsHand({ parameters: { wearingSlot: 'HAND' } })).toBe(true);
    expect(needsHand({ parameters: { shortcut: 'true' } })).toBe(false);
    expect(needsHand(null)).toBe(false);
  });
});

describe('isForFighting', () => {
  it('leaves only what neither needs a hand nor is aimed at a distance', () => {
    expect(isForFighting(null)).toBe(true);
    expect(isForFighting({ parameters: { wearingSlot: 'HAND' } })).toBe(true);
    expect(isForFighting({ parameters: { range: '12' } })).toBe(true);
    expect(isForFighting({ parameters: { shortcut: 'true' } })).toBe(false);
    expect(isForFighting({})).toBe(false);
  });
});
