import { findGroundTiles, randomGroundPoint, type GroundSource } from './GroundArea';

/** Ground with the given height of the top block for each column */
function ground(topBlock: (x: number, z: number) => number, offsets?: number[]): GroundSource {
  return {
    getBlockAt: (x, y, z) =>
      y <= topBlock(x, z) ? ({ block: { offsets }, currentModifier: { physics: { solid: true } } } as any) : undefined,
  };
}

const CENTER = { x: 0.5, y: 60, z: 0.5 };

describe('findGroundTiles', () => {
  it('covers the circle, not its square', () => {
    const tiles = findGroundTiles(ground(() => 59), CENTER, 2.1);

    expect(tiles).toHaveLength(21);
    expect(tiles.every((tile) => tile.heights.every((height) => height === 60))).toBe(true);
    expect(tiles.some((tile) => tile.x === 2 && tile.z === 2)).toBe(false);
  });

  it('follows steps and slopes', () => {
    // The corners at x+1 are lower
    const offsets = new Array(24).fill(0);
    offsets[16] = offsets[19] = -0.5;
    const tiles = findGroundTiles(ground((x) => (x > 0 ? 60 : 59), offsets), CENTER, 1);

    expect(tiles.find((tile) => tile.x === 1 && tile.z === 0)?.heights).toEqual([61, 60.5, 60.5, 61]);
    expect(tiles.find((tile) => tile.x === 0 && tile.z === 0)?.heights).toEqual([60, 59.5, 59.5, 60]);
  });

  it('lies on the ground even if the target jumps', () => {
    const tiles = findGroundTiles(ground(() => 59), { ...CENTER, y: 61.2 }, 1);

    expect(tiles[0].heights[0]).toBe(60);
  });

  it('leaves out walls and holes', () => {
    const tiles = findGroundTiles(ground((x) => (x > 0 ? 80 : x < 0 ? 20 : 59)), CENTER, 1);

    expect(tiles.every((tile) => tile.x === 0)).toBe(true);
  });
});

describe('randomGroundPoint', () => {
  it('stays on the ground inside of the circle', () => {
    const tiles = findGroundTiles(ground((x) => (x > 0 ? 60 : 59)), CENTER, 2);

    for (let i = 0; i < 200; i++) {
      const point = randomGroundPoint(tiles, CENTER, 2);
      if (!point) continue;
      expect(Math.hypot(point.x - CENTER.x, point.z - CENTER.z)).toBeLessThanOrEqual(2);
      expect(point.y).toBe(point.x >= 1 ? 61 : 60);
    }
  });

  it('follows a slope', () => {
    const tile = { x: 0, z: 0, heights: [60, 61, 61, 60] as [number, number, number, number] };

    expect(randomGroundPoint([tile], CENTER, 2, () => 0.5)).toEqual({ x: 0.5, y: 60.5, z: 0.5 });
  });

  it('finds nothing without ground', () => {
    expect(randomGroundPoint([], CENTER, 2)).toBeUndefined();
  });
});
