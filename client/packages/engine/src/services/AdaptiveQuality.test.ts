import { AdaptiveQuality, MAX_REDUCTION_LEVEL } from './AdaptiveQuality';

describe('AdaptiveQuality', () => {
  let quality: AdaptiveQuality;
  let now: number;

  /** Run frames of the same length for some seconds */
  const run = (seconds: number, frameMs: number) => {
    const end = now + seconds * 1000;
    while (now < end) {
      now += frameMs;
      quality.addFrame(frameMs, now);
    }
  };

  beforeEach(() => {
    quality = new AdaptiveQuality();
    now = 0;
  });

  it('keeps full quality while the picture is smooth', () => {
    run(60, 20);
    expect(quality.level).toBe(0);
  });

  it('reduces step by step while it stutters', () => {
    run(2.2, 100);
    expect(quality.level).toBe(1);
    run(20, 100);
    expect(quality.level).toBe(MAX_REDUCTION_LEVEL);
  });

  it('ignores a single hitch and pauses', () => {
    run(1, 20);
    quality.addFrame(600, (now += 600));
    run(3, 20);
    quality.addFrame(30_000, (now += 30_000));
    run(3, 20);
    expect(quality.level).toBe(0);
  });

  it('tries better quality after ten seconds', () => {
    run(2.2, 100);
    run(8, 20);
    expect(quality.level).toBe(1);
    run(5, 20);
    expect(quality.level).toBe(0);
  });

  it('waits longer if the stutter comes back with the better quality', () => {
    run(2.2, 100);
    run(13, 20);
    expect(quality.level).toBe(0);

    run(3, 100);
    expect(quality.level).toBe(1);
    run(14, 20);
    expect(quality.level).toBe(1);
    run(9, 20);
    expect(quality.level).toBe(0);
  });

  it('goes back to full quality on reset', () => {
    run(10, 100);
    quality.reset();
    expect(quality.level).toBe(0);
  });
});
