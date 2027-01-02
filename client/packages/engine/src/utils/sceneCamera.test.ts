import { isHit, sceneViewAt, type CameraView, type SceneShot } from './sceneCamera';

const PLAYER: CameraView = { x: 0, y: 2, z: 0, yaw: 0, pitch: 0 };
const noTarget = () => undefined;

describe('sceneViewAt', () => {
  it('is there at once without seconds and stays until the next shot', () => {
    const shots: SceneShot[] = [
      { at: 1000, x: 10, y: 5, z: 0, yaw: 90, pitch: 45 },
      { at: 3000, x: 20, y: 5, z: 0, yaw: 90 },
    ];

    expect(sceneViewAt(shots, 500, PLAYER, noTarget)).toBeUndefined();
    const view = sceneViewAt(shots, 1000, PLAYER, noTarget)!;
    expect(view.x).toBe(10);
    expect(view.yaw).toBeCloseTo(Math.PI / 2);
    expect(view.pitch).toBeCloseTo(Math.PI / 4);
    expect(sceneViewAt(shots, 2999, PLAYER, noTarget)!.x).toBe(10);
    expect(sceneViewAt(shots, 9000, PLAYER, noTarget)!.x).toBe(20);
  });

  it('glides from the eyes of the player and back to them', () => {
    const shots: SceneShot[] = [
      { at: 0, seconds: 2, x: 10, y: 2, z: 0, yaw: 0 },
      { at: 4000, seconds: 1 },
    ];

    expect(sceneViewAt(shots, 0, PLAYER, noTarget)!.x).toBe(0);
    expect(sceneViewAt(shots, 1000, PLAYER, noTarget)!.x).toBeCloseTo(5);
    expect(sceneViewAt(shots, 2000, PLAYER, noTarget)!.x).toBe(10);
    expect(sceneViewAt(shots, 4500, PLAYER, noTarget)!.x).toBeCloseTo(5);
    expect(sceneViewAt(shots, 5000, PLAYER, noTarget)).toBeUndefined();
  });

  it('goes on from where an interrupted glide has come to', () => {
    const shots: SceneShot[] = [
      { at: 0, seconds: 2, x: 10, y: 2, z: 0, yaw: 0 },
      { at: 1000, seconds: 2, x: 5, y: 2, z: 10, yaw: 0 },
    ];

    const view = sceneViewAt(shots, 1000, PLAYER, noTarget)!;
    expect(view.x).toBeCloseTo(5);
    expect(view.z).toBeCloseTo(0);
  });

  it('follows an entity with its look', () => {
    const shots: SceneShot[] = [{ at: 0, x: 0, y: 5, z: 0, lookAt: 'mira' }];
    const mira = { x: 5, y: 0, z: 0 };

    const view = sceneViewAt(shots, 100, PLAYER, () => mira)!;
    expect(view.yaw).toBeCloseTo(Math.PI / 2);
    expect(view.pitch).toBeCloseTo(Math.PI / 4);
    mira.x = -5;
    expect(sceneViewAt(shots, 200, PLAYER, () => mira)!.yaw).toBeCloseTo(-Math.PI / 2);
    expect(sceneViewAt(shots, 200, { ...PLAYER, yaw: 1 }, noTarget)!.yaw).toBe(1);
  });

  it('turns the shorter way round', () => {
    const shots: SceneShot[] = [{ at: 0, seconds: 2, x: 0, y: 2, z: 0, yaw: -170 }];
    const player = { ...PLAYER, yaw: (170 * Math.PI) / 180 };

    expect(Math.cos(sceneViewAt(shots, 1000, player, noTarget)!.yaw)).toBeCloseTo(-1);
  });
});

describe('isHit', () => {
  it('ignores the correction of regenerated health', () => {
    expect(isHit(50.51, 50)).toBe(false);
    expect(isHit(50, 50.03)).toBe(false);
  });

  it('notices lost health', () => {
    expect(isHit(50.51, 46)).toBe(true);
  });
});
