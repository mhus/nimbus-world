/**
 * ScrawlExecutor Unit Tests
 * Tests the execution logic for all scrawl step types
 */

import { ScrawlExecutor } from './ScrawlExecutor';
import { ScrawlEffectFactory, ScrawlEffectRegistry } from './ScrawlEffectFactory';
import { ScrawlEffectHandler } from './ScrawlEffectHandler';
import type { ScrawlExecContext } from './ScrawlExecContext';
import type { EffectDeps } from './ScrawlEffectHandler';
import type {
  ScrawlScript,
  ScrawlScriptLibrary,
  ScrawlStep,
  ScrawlSubject,
} from '@nimbus/shared';
import type { AppContext } from '../AppContext';

// Polyfill requestAnimationFrame for Node.js/Jest environment
global.requestAnimationFrame = ((callback: FrameRequestCallback) => {
  return setTimeout(callback, 0) as any;
}) as any;

describe('ScrawlExecutor', () => {
  let mockAppContext: AppContext;
  let mockScriptLibrary: ScrawlScriptLibrary;
  let effectRegistry: ScrawlEffectRegistry;
  let effectFactory: ScrawlEffectFactory;
  let effectDeps: EffectDeps;

  // Mock effect handler for testing
  class TestEffectHandler extends ScrawlEffectHandler<{ value: string }> {
    static calls: Array<{ value: string; options: any; ctx: ScrawlExecContext }> = [];

    execute(ctx: ScrawlExecContext): void {
      TestEffectHandler.calls.push({
        value: this.options.value,
        options: this.options,
        ctx,
      });
    }
  }

  beforeEach(() => {
    // Reset test effect handler calls
    TestEffectHandler.calls = [];

    // Create mock AppContext
    mockAppContext = {
      services: {
        client: {} as any,
      },
      config: {} as any,
      serverInfo: null,
      worldInfo: null,
      playerInfo: null,
      sessionId: null,
      defaultHardwareScaling: 1,
      mapMarkers: new Map(),
    };

    // Create effect dependencies
    effectDeps = {
      log: jest.fn(),
      now: () => performance.now() / 1000,
    };

    // Create effect registry and factory
    effectRegistry = new ScrawlEffectRegistry();
    effectRegistry.register('test', TestEffectHandler);
    effectFactory = new ScrawlEffectFactory(effectRegistry, effectDeps);

    // Create mock script library
    mockScriptLibrary = {
      get: jest.fn(),
      load: jest.fn(),
      has: jest.fn(),
    };
  });

  describe('Basic Step Execution', () => {
    it('should execute a simple Play step', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Play',
          effectId: 'test',
          ctx: { value: 'hello' },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('hello');
    });

    it('should execute a Wait step', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Wait',
          seconds: 0.05, // 50ms
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      const startTime = Date.now();
      await executor.start();
      const elapsed = Date.now() - startTime;

      // Should have waited at least 50ms
      expect(elapsed).toBeGreaterThanOrEqual(45); // Allow some tolerance
    });

    it('should execute a Sequence of steps', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'Play', effectId: 'test', ctx: { value: 'first' } },
            { kind: 'Play', effectId: 'test', ctx: { value: 'second' } },
            { kind: 'Play', effectId: 'test', ctx: { value: 'third' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(3);
      expect(TestEffectHandler.calls[0].value).toBe('first');
      expect(TestEffectHandler.calls[1].value).toBe('second');
      expect(TestEffectHandler.calls[2].value).toBe('third');
    });
  });

  describe('Parallel Execution', () => {
    it('should execute Parallel steps concurrently', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Parallel',
          steps: [
            { kind: 'Play', effectId: 'test', ctx: { value: 'a' } },
            { kind: 'Play', effectId: 'test', ctx: { value: 'b' } },
            { kind: 'Play', effectId: 'test', ctx: { value: 'c' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(3);
      // Order might vary due to parallel execution
      const values = TestEffectHandler.calls.map((c) => c.value).sort();
      expect(values).toEqual(['a', 'b', 'c']);
    });
  });

  describe('Repeat Step', () => {
    it('should repeat a step N times', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Repeat',
          times: 3,
          step: { kind: 'Play', effectId: 'test', ctx: { value: 'repeat' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(3);
      expect(TestEffectHandler.calls.every((c) => c.value === 'repeat')).toBe(true);
    });

    it('should repeat until event is emitted', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Repeat',
          untilEvent: 'stop',
          step: { kind: 'Play', effectId: 'test', ctx: { value: 'loop' } },
        },
      };
      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      const promise = executor.start();
      await new Promise((resolve) => setTimeout(resolve, 30));
      executor.emit('stop');
      await promise;

      expect(TestEffectHandler.calls.length).toBeGreaterThan(1);
    });

    it('should end a repetition without event when it is cancelled', async () => {
      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        {
          id: 'test-script',
          root: {
            kind: 'Repeat',
            untilEvent: 'never',
            step: { kind: 'Play', effectId: 'test', ctx: { value: 'loop' } },
          },
        },
        {}
      );

      const promise = executor.start();
      await new Promise((resolve) => setTimeout(resolve, 30));
      executor.cancel();
      await promise;

      expect(TestEffectHandler.calls.length).toBeGreaterThan(0);
    });
  });

  describe('ForEach Step', () => {
    it('should iterate over a collection', async () => {
      const patients: ScrawlSubject[] = [
        { position: { x: 0, y: 0, z: 0 }, entityId: 'e1' },
        { position: { x: 1, y: 0, z: 0 }, entityId: 'e2' },
        { position: { x: 2, y: 0, z: 0 }, entityId: 'e3' },
      ];

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'ForEach',
          collection: '$patients',
          itemVar: '$patient',
          step: { kind: 'Play', effectId: 'test', ctx: { value: 'hit' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        { patients }
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(3);
    });

    it('should handle empty collections', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'ForEach',
          collection: '$patients',
          itemVar: '$patient',
          step: { kind: 'Play', effectId: 'test', ctx: { value: 'hit' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        { patients: [] }
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(0);
    });
  });

  describe('Conditional Execution (If)', () => {
    it('should execute then branch when condition is true', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'If',
          cond: { kind: 'VarEquals', name: 'test', value: 42 },
          then: { kind: 'Play', effectId: 'test', ctx: { value: 'yes' } },
          else: { kind: 'Play', effectId: 'test', ctx: { value: 'no' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      executor.setVar('test', 42);
      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('yes');
    });

    it('should execute else branch when condition is false', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'If',
          cond: { kind: 'VarEquals', name: 'test', value: 42 },
          then: { kind: 'Play', effectId: 'test', ctx: { value: 'yes' } },
          else: { kind: 'Play', effectId: 'test', ctx: { value: 'no' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      executor.setVar('test', 99);
      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('no');
    });

    it('should evaluate Chance condition', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'If',
          cond: { kind: 'Chance', p: 1.0 }, // Always true
          then: { kind: 'Play', effectId: 'test', ctx: { value: 'lucky' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('lucky');
    });

    it('should evaluate HasTargets condition', async () => {
      const patients: ScrawlSubject[] = [
        { position: { x: 0, y: 0, z: 0 }, entityId: 'e1' },
        { position: { x: 1, y: 0, z: 0 }, entityId: 'e2' },
      ];

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'If',
          cond: { kind: 'HasTargets', min: 2 },
          then: { kind: 'Play', effectId: 'test', ctx: { value: 'multiple' } },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        { patients }
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('multiple');
    });
  });

  describe('Variables', () => {
    it('should set and get variables', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'SetVar', name: 'counter', value: 10 },
            { kind: 'Play', effectId: 'test', ctx: { value: 'done' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(executor.getVar('counter')).toBe(10);
    });
  });

  describe('Events', () => {
    it('should emit and wait for events', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Parallel',
          steps: [
            {
              kind: 'Sequence',
              steps: [
                { kind: 'WaitEvent', name: 'trigger' },
                { kind: 'Play', effectId: 'test', ctx: { value: 'triggered' } },
              ],
            },
            {
              kind: 'Sequence',
              steps: [
                { kind: 'Wait', seconds: 0.01 },
                { kind: 'EmitEvent', name: 'trigger' },
              ],
            },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('triggered');
    });

    it('should timeout when waiting for event', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'WaitEvent', name: 'never', timeout: 0.05 },
            { kind: 'Play', effectId: 'test', ctx: { value: 'timeout' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      const startTime = Date.now();
      await executor.start();
      const elapsed = Date.now() - startTime;

      expect(elapsed).toBeGreaterThanOrEqual(45); // Should have waited
      expect(TestEffectHandler.calls).toHaveLength(1);
    });
  });

  describe('LOD Switch', () => {
    it('should execute step for current LOD level', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'LodSwitch',
          levels: {
            high: { kind: 'Play', effectId: 'test', ctx: { value: 'high' } },
            medium: { kind: 'Play', effectId: 'test', ctx: { value: 'medium' } },
            low: { kind: 'Play', effectId: 'test', ctx: { value: 'low' } },
          },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        { lodLevel: 'high' }
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('high');
    });

    it('should default to medium LOD if not specified', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'LodSwitch',
          levels: {
            medium: { kind: 'Play', effectId: 'test', ctx: { value: 'medium' } },
          },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('medium');
    });
  });

  describe('Call (Sub-Scripts)', () => {
    it('should call a sub-script', async () => {
      const subScript: ScrawlScript = {
        id: 'sub-script',
        root: { kind: 'Play', effectId: 'test', ctx: { value: 'sub' } },
      };

      (mockScriptLibrary.load as jest.Mock).mockResolvedValue(subScript);

      const script: ScrawlScript = {
        id: 'main-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'Play', effectId: 'test', ctx: { value: 'before' } },
            { kind: 'Call', scriptId: 'sub-script' },
            { kind: 'Play', effectId: 'test', ctx: { value: 'after' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(mockScriptLibrary.load).toHaveBeenCalledWith('sub-script');
      expect(TestEffectHandler.calls).toHaveLength(3);
      expect(TestEffectHandler.calls[0].value).toBe('before');
      expect(TestEffectHandler.calls[1].value).toBe('sub');
      expect(TestEffectHandler.calls[2].value).toBe('after');
    });

    it('should pass arguments to sub-script', async () => {
      const subScript: ScrawlScript = {
        id: 'sub-script',
        root: { kind: 'Play', effectId: 'test', ctx: { value: 'sub' } },
      };

      (mockScriptLibrary.load as jest.Mock).mockResolvedValue(subScript);

      const script: ScrawlScript = {
        id: 'main-script',
        root: {
          kind: 'Call',
          scriptId: 'sub-script',
          args: { customValue: 123 },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].ctx.customValue).toBe(123);
    });
  });

  describe('Subject Resolution', () => {
    it('should resolve $actor reference', async () => {
      const actor: ScrawlSubject = {
        position: { x: 0, y: 0, z: 0 },
        entityId: 'player',
      };

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Play',
          effectId: 'test',
          ctx: { source: '$actor', value: 'actor-effect' },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        { actor }
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].ctx.actor).toBe(actor);
    });

    it('should resolve $patient[N] reference', async () => {
      const patients: ScrawlSubject[] = [
        { position: { x: 0, y: 0, z: 0 }, entityId: 'e1' },
        { position: { x: 1, y: 0, z: 0 }, entityId: 'e2' },
      ];

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Play',
          effectId: 'test',
          ctx: { target: '$patient[1]', value: 'targeted' },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        { patients }
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].ctx.patients).toHaveLength(1);
      expect(TestEffectHandler.calls[0].ctx.patients![0]).toBe(patients[1]);
    });
  });

  describe('Options of a Play step', () => {
    const play = async (ctx: Record<string, any>, vars: Record<string, any>) => {
      const script: ScrawlScript = { id: 'options', root: { kind: 'Play', effectId: 'test', ctx } };
      await new ScrawlExecutor(effectFactory, mockScriptLibrary, mockAppContext, script, { vars }).start();
      return TestEffectHandler.calls[0].options;
    };

    it('takes parameters, otherwise the default, otherwise leaves the option out', async () => {
      const options = await play(
        { color: '$color:#ffffff', radius: '$radius:3', alpha: '$alpha' },
        { color: '#ff0000' }
      );

      expect(options).toEqual({ color: '#ff0000', radius: 3 });
    });

    it('gives the hand of the source and the body of the entity it hits', async () => {
      const options = await play(
        { source: '$sourcePos', target: '$targetPos' },
        {
          source: { position: { x: 0, y: 60, z: 0 }, entityId: '@player' },
          target: { currentPosition: { x: 0, y: 60, z: 5 }, id: 'grauer' },
        }
      );

      expect(options.source).toEqual({ x: 0.3, y: 61.2, z: 0.6 });
      expect(options.target).toEqual({ x: 0, y: 61, z: 5 });
    });

    it('keeps a position in a variable, the target moves on', async () => {
      const target = { currentPosition: { x: 1, y: 60, z: 2 }, id: 'grauer' };
      effectRegistry.register(
        'move',
        class extends ScrawlEffectHandler<unknown> {
          execute(): void {
            target.currentPosition.x = 9;
          }
        }
      );
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'SetVar', name: 'place', value: '$targetGround' },
            { kind: 'Play', effectId: 'move' },
            { kind: 'Play', effectId: 'test', ctx: { kept: '$place', now: '$targetGround' } },
          ],
        },
      };

      await new ScrawlExecutor(effectFactory, mockScriptLibrary, mockAppContext, script, { vars: { target } }).start();

      const { options } = TestEffectHandler.calls[0];
      expect(options.kept).toEqual({ x: 1, y: 60, z: 2 });
      expect(options.now).toEqual({ x: 9, y: 60, z: 2 });
    });

    it('hits a block in its middle, the server sends that as position', async () => {
      const block = { block: { position: { x: 3, y: 60, z: 4 } } };
      expect((await play({ position: '$targetPos' }, { target: block })).position).toEqual({ x: 3.5, y: 60.5, z: 4.5 });
    });
  });

  describe('Control Flow', () => {
    it('should cancel execution', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'Play', effectId: 'test', ctx: { value: 'first' } },
            { kind: 'Wait', seconds: 1.0 },
            { kind: 'Play', effectId: 'test', ctx: { value: 'second' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      const promise = executor.start();

      // Cancel after 10ms
      setTimeout(() => executor.cancel(), 10);

      await promise;

      // Should have executed first step but not second
      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('first');
      expect(executor.isCancelled()).toBe(true);
    });

    it('should pause and resume execution', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'Play', effectId: 'test', ctx: { value: 'first' } },
            { kind: 'Wait', seconds: 0.5 },
            { kind: 'Play', effectId: 'test', ctx: { value: 'second' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      const promise = executor.start();

      // Pause after 10ms
      setTimeout(() => {
        executor.pause();
        expect(executor.isPaused()).toBe(true);
      }, 10);

      // Resume after 100ms
      setTimeout(() => executor.resume(), 100);

      const startTime = Date.now();
      await promise;
      const elapsed = Date.now() - startTime;

      // Should have taken longer due to pause
      expect(elapsed).toBeGreaterThan(100);
      expect(TestEffectHandler.calls).toHaveLength(2);
    });
  });

  describe('Named Sequences', () => {
    it('should execute main sequence when no root defined', async () => {
      const script: ScrawlScript = {
        id: 'test-script',
        sequences: {
          main: {
            name: 'main',
            step: { kind: 'Play', effectId: 'test', ctx: { value: 'main' } },
          },
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('main');
    });
  });

  describe('Command Step (StepCmd)', () => {
    it('should execute a command via StepCmd', async () => {
      const mockCommandService = {
        executeCommand: jest.fn().mockResolvedValue('ok'),
      };

      mockAppContext.services.command = mockCommandService as any;

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Cmd',
          cmd: 'notification',
          parameters: [20, 'null', 'Test message'],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(mockCommandService.executeCommand).toHaveBeenCalledWith('notification', [
        20,
        'null',
        'Test message',
      ]);
    });

    it('should handle command execution in sequence', async () => {
      const mockCommandService = {
        executeCommand: jest.fn().mockResolvedValue('ok'),
      };

      mockAppContext.services.command = mockCommandService as any;

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'Play', effectId: 'test', ctx: { value: 'before' } },
            { kind: 'Cmd', cmd: 'help', parameters: [] },
            { kind: 'Play', effectId: 'test', ctx: { value: 'after' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      expect(mockCommandService.executeCommand).toHaveBeenCalledWith('help', []);
      expect(TestEffectHandler.calls).toHaveLength(2);
      expect(TestEffectHandler.calls[0].value).toBe('before');
      expect(TestEffectHandler.calls[1].value).toBe('after');
    });

    it('should handle command errors gracefully', async () => {
      const mockCommandService = {
        executeCommand: jest.fn().mockRejectedValue(new Error('Command failed')),
      };

      mockAppContext.services.command = mockCommandService as any;

      const script: ScrawlScript = {
        id: 'test-script',
        root: {
          kind: 'Sequence',
          steps: [
            { kind: 'Cmd', cmd: 'invalid', parameters: [] },
            { kind: 'Play', effectId: 'test', ctx: { value: 'continued' } },
          ],
        },
      };

      const executor = new ScrawlExecutor(
        effectFactory,
        mockScriptLibrary,
        mockAppContext,
        script,
        {}
      );

      await executor.start();

      // Should continue despite command error
      expect(TestEffectHandler.calls).toHaveLength(1);
      expect(TestEffectHandler.calls[0].value).toBe('continued');
    });
  });
});
