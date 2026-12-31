import { getLogger } from '@nimbus/shared';
import type { ScrawlStep } from '@nimbus/shared';

const logger = getLogger('ScrawlDebugger');

/** 'step' waits before each step, 'trace' only records the steps */
export type ScrawlDebugMode = 'off' | 'step' | 'trace';

/** One step as the debugger has seen it, the options are already resolved */
export interface ScrawlDebugEntry {
  /** Milliseconds since the debugger was switched on */
  time: number;
  executorId: string;
  scriptId: string;
  kind: ScrawlStep['kind'];
  effectId?: string;
  options?: Record<string, any>;
  waiting: boolean;
  error?: string;
}

interface WaitingStep {
  entry: ScrawlDebugEntry;
  release: () => void;
}

const MAX_ENTRIES = 500;

/**
 * Records the steps of scrawl scripts and can stop before each of them.
 */
export class ScrawlDebugger {
  private mode: ScrawlDebugMode = 'off';
  private filter: string | undefined;
  private startTime = 0;
  private entries: ScrawlDebugEntry[] = [];
  private waiting: WaitingStep[] = [];

  /**
   * @param filter Only scripts with this text in the id, all if not set
   */
  start(mode: ScrawlDebugMode, filter?: string): void {
    this.releaseAll();
    this.mode = mode;
    this.filter = filter;
    if (mode !== 'off') {
      this.entries = [];
      this.startTime = performance.now();
    }
  }

  isActiveFor(scriptId: string): boolean {
    return this.mode !== 'off' && (!this.filter || scriptId.includes(this.filter));
  }

  /**
   * Record a step, in mode 'step' the promise resolves when the step is released.
   */
  async beforeStep(entry: Omit<ScrawlDebugEntry, 'time' | 'waiting'>): Promise<ScrawlDebugEntry> {
    const recorded: ScrawlDebugEntry = {
      ...entry,
      time: Math.round(performance.now() - this.startTime),
      waiting: this.mode === 'step',
    };
    this.entries.push(recorded);
    if (this.entries.length > MAX_ENTRIES) {
      this.entries.shift();
    }
    logger.info(`${recorded.waiting ? 'Waiting before' : 'Step'} ${recorded.kind} ${recorded.effectId ?? ''}`, {
      executorId: recorded.executorId,
      scriptId: recorded.scriptId,
      options: recorded.options,
    });

    if (recorded.waiting) {
      await new Promise<void>((resolve) => this.waiting.push({ entry: recorded, release: resolve }));
      recorded.waiting = false;
    }
    return recorded;
  }

  /**
   * Release the step that waits longest.
   *
   * @returns The released step, undefined if none is waiting
   */
  step(executorId?: string): ScrawlDebugEntry | undefined {
    const index = this.waiting.findIndex((w) => !executorId || w.entry.executorId === executorId);
    if (index < 0) return undefined;
    const [next] = this.waiting.splice(index, 1);
    next.release();
    return next.entry;
  }

  /** Release all steps and only record from now on */
  continue(): number {
    if (this.mode === 'step') {
      this.mode = 'trace';
    }
    return this.releaseAll();
  }

  /** Release the steps of an executor that was cancelled */
  releaseExecutor(executorId: string): void {
    while (this.step(executorId)) {
      // step() releases one after the other
    }
  }

  getStatus(): { mode: ScrawlDebugMode; filter?: string; waiting: ScrawlDebugEntry[] } {
    return { mode: this.mode, filter: this.filter, waiting: this.waiting.map((w) => ({ ...w.entry })) };
  }

  getEntries(): ScrawlDebugEntry[] {
    return this.entries.map((entry) => ({ ...entry }));
  }

  private releaseAll(): number {
    const released = this.waiting;
    this.waiting = [];
    released.forEach((w) => w.release());
    return released.length;
  }
}

/**
 * Copy of step options that can be printed: vectors as x/y/z, engine objects only by name.
 */
export function describeOptions(value: any, depth = 0): any {
  if (value === null || typeof value !== 'object') {
    return typeof value === 'function' ? '[function]' : value;
  }
  if (Array.isArray(value)) {
    return depth > 3 ? `[${value.length}]` : value.map((v) => describeOptions(v, depth + 1));
  }
  if (typeof value.x === 'number' && typeof value.y === 'number' && typeof value.z === 'number') {
    return { x: value.x, y: value.y, z: value.z };
  }
  const isPlain = Object.getPrototypeOf(value) === Object.prototype;
  if (!isPlain || depth > 3) {
    return `[${value.constructor?.name ?? 'object'}]`;
  }
  return Object.fromEntries(Object.entries(value).map(([k, v]) => [k, describeOptions(v, depth + 1)]));
}
