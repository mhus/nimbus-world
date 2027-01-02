import { findCloseTarget } from './closeTarget';

const FIGURE = { x: 10, y: 60, z: 10 };
const at = (id: string, x: number, z: number, y = 60) => ({ id, currentPosition: { x, y, z } });

describe('findCloseTarget', () => {
  it('takes the nearest one in front of the figure', () => {
    expect(findCloseTarget(FIGURE, 0, 4, [at('far', 10, 13), at('near', 10.5, 12), at('behind', 10, 9)])?.id).toBe(
      'near'
    );
  });

  it('follows the direction of the figure', () => {
    const both = [at('north', 10, 12), at('east', 12, 10)];
    expect(findCloseTarget(FIGURE, Math.PI / 2, 4, both)?.id).toBe('east');
  });

  it('ignores who is beside, out of reach or on another level', () => {
    expect(
      findCloseTarget(FIGURE, 0, 4, [at('beside', 12, 10.5), at('away', 10, 15), at('below', 10, 12, 56)])
    ).toBeNull();
  });

  it('finds who touches the figure', () => {
    expect(findCloseTarget(FIGURE, 0, 4, [at('touching', 10.6, 10.1)])?.id).toBe('touching');
  });
});
