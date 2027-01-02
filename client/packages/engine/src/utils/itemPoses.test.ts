import { ENTITY_POSES } from '@nimbus/shared';
import { getUsePose } from './itemPoses';

describe('getUsePose', () => {
  it('strikes with every weapon', () => {
    for (const pose of ['sword', 'bow', 'cast', 'attack']) expect(getUsePose(pose)).toBe(ENTITY_POSES.ATTACK);
  });

  it('knows the poses of the models and ignores everything else', () => {
    expect(getUsePose('wave')).toBe(ENTITY_POSES.WAVE);
    for (const pose of ['hold', 'drink', 'nonsense', '', undefined]) expect(getUsePose(pose)).toBeUndefined();
  });
});
