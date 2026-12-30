import { ENTITY_POSES, type EntityPathway } from '@nimbus/shared';
import { interpolatePathway } from './PathwayInterpolation';

describe('interpolatePathway', () => {
  const waypoint = (timestamp: number, x: number, y: number, pose: unknown) => ({
    timestamp,
    target: { x, y: 60, z: 0 },
    rotation: { y, p: 0 },
    pose,
  });
  const pathway = {
    entityId: 'deer',
    startAt: 1000,
    waypoints: [waypoint(1000, 0, 170, '1'), waypoint(3000, 4, -170, 'WALK'), waypoint(4000, 4, -170, 0)],
  } as unknown as EntityPathway;

  it('moves evenly between the waypoints', () => {
    const state = interpolatePathway(pathway, 1500)!;
    expect(state.position.x).toBeCloseTo(1);
    expect(state.velocity).toBeCloseTo(2);
    expect(state.pose).toBe(ENTITY_POSES.WALK);
  });

  it('turns the shorter way round', () => {
    expect(interpolatePathway(pathway, 2000)!.rotation.y).toBeCloseTo(180);
  });

  it('stays at the ends of the pathway', () => {
    expect(interpolatePathway(pathway, 0)!.position.x).toBe(0);
    expect(interpolatePathway(pathway, 9000)).toMatchObject({
      position: { x: 4 },
      pose: ENTITY_POSES.IDLE,
      velocity: 0,
    });
  });

  it('knows nothing without waypoints', () => {
    expect(interpolatePathway({ ...pathway, waypoints: [] }, 1500)).toBeNull();
  });
});
