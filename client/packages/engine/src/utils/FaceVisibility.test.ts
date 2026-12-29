import { BlockTypeType, FaceFlag, type BlockType } from '@nimbus/shared';
import type { ClientBlock } from '../types/ClientBlock';
import { coversFaces, uncoverNeighborFaces } from './FaceVisibility';

const chunkWith = (entries: Record<string, number | undefined>): Map<string, ClientBlock> =>
  new Map(
    Object.entries(entries).map(([key, faceVisibility]) => [key, { block: { faceVisibility } } as unknown as ClientBlock])
  );

describe('uncoverNeighborFaces', () => {
  it('shows exactly the faces that point to the position', () => {
    const blocks = chunkWith({
      '5,11,5': 0,
      '5,9,5': 0,
      '6,10,5': 0,
      '4,10,5': 0,
      '5,10,6': FaceFlag.TOP,
      '5,10,4': 0,
      '6,10,6': 0,
    });

    uncoverNeighborFaces(blocks, { x: 5, y: 10, z: 5 });

    expect(Object.fromEntries([...blocks].map(([key, value]) => [key, value.block.faceVisibility]))).toEqual({
      '5,11,5': FaceFlag.BOTTOM,
      '5,9,5': FaceFlag.TOP,
      '6,10,5': FaceFlag.LEFT,
      '4,10,5': FaceFlag.RIGHT,
      '5,10,6': FaceFlag.TOP | FaceFlag.BACK,
      '5,10,4': FaceFlag.FRONT,
      '6,10,6': 0,
    });
  });

  it('keeps fixed blocks and blocks that show all faces', () => {
    const blocks = chunkWith({ '1,0,0': FaceFlag.FIXED, '-1,0,0': undefined });

    uncoverNeighborFaces(blocks, { x: 0, y: 0, z: 0 });

    expect(blocks.get('1,0,0')?.block.faceVisibility).toBe(FaceFlag.FIXED);
    expect(blocks.get('-1,0,0')?.block.faceVisibility).toBeUndefined();
  });
});

describe('coversFaces', () => {
  it.each([
    [BlockTypeType.GROUND, true],
    ['GROUND', true],
    ['BLOCK', true],
    ['PATH', true],
    ['STAIRS', false],
    [BlockTypeType.PLANT, false],
    [undefined, false],
  ])('%s -> %s', (type, expected) => {
    expect(coversFaces({ type } as unknown as BlockType)).toBe(expected);
  });
});
