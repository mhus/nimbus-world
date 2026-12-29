/** Strongest reduction, level 0 is full quality */
export const MAX_REDUCTION_LEVEL = 3;

/** Frames are judged in windows of this length */
const WINDOW_MS = 2_000;

/** A frame that takes longer is felt as stutter (less than 25 fps) */
const SLOW_FRAME_MS = 40;

/** Part of the time that has to be spent in slow frames; a single hitch does not count */
const STUTTER_SHARE = 0.5;

/** Longer gaps are no stutter: hidden tab, sleep, debugger */
const PAUSE_MS = 1_500;

/** How long a reduction stays before better quality is tried again */
const HOLD_MS = 10_000;
const MAX_HOLD_MS = 160_000;

/** After this time without stutter a new reduction starts with the short hold time again */
const CALM_MS = 60_000;

/**
 * Decides from the frame times how much the quality has to be reduced.
 *
 * Stutter reduces by one level at once. After the hold time one level is given back. If that
 * brings the stutter back, the next hold time is twice as long, so the picture does not
 * change all the time.
 */
export class AdaptiveQuality {
  private currentLevel = 0;
  private windowMs = 0;
  private slowMs = 0;
  private holdMs = HOLD_MS;
  private holdUntil = 0;
  private lastStutter = 0;
  private lastRaise = Number.NEGATIVE_INFINITY;

  get level(): number {
    return this.currentLevel;
  }

  /**
   * Add a frame
   *
   * @param frameMs Time since the last frame
   * @param now Current time in ms
   * @returns true if the level has changed
   */
  addFrame(frameMs: number, now: number): boolean {
    if (frameMs >= PAUSE_MS) {
      this.resetWindow();
      return false;
    }

    this.windowMs += frameMs;
    if (frameMs > SLOW_FRAME_MS) this.slowMs += frameMs;
    if (this.windowMs < WINDOW_MS) return false;

    const stutters = this.slowMs >= this.windowMs * STUTTER_SHARE;
    this.resetWindow();
    return stutters ? this.reduce(now) : this.raise(now);
  }

  /** Forget the frames of the current window, e.g. after a pause */
  resetWindow(): void {
    this.windowMs = 0;
    this.slowMs = 0;
  }

  /** Back to full quality */
  reset(): void {
    this.resetWindow();
    this.currentLevel = 0;
    this.holdMs = HOLD_MS;
    this.holdUntil = 0;
    this.lastRaise = Number.NEGATIVE_INFINITY;
  }

  private reduce(now: number): boolean {
    if (now - this.lastRaise <= HOLD_MS) {
      this.holdMs = Math.min(this.holdMs * 2, MAX_HOLD_MS);
      this.lastRaise = Number.NEGATIVE_INFINITY;
    } else if (now - this.lastStutter > Math.max(CALM_MS, this.holdMs * 2)) {
      this.holdMs = HOLD_MS;
    }
    this.lastStutter = now;
    this.holdUntil = now + this.holdMs;
    if (this.currentLevel >= MAX_REDUCTION_LEVEL) return false;
    this.currentLevel++;
    return true;
  }

  private raise(now: number): boolean {
    if (this.currentLevel === 0 || now < this.holdUntil) return false;
    this.currentLevel--;
    this.lastRaise = now;
    this.holdUntil = now + HOLD_MS;
    return true;
  }
}
