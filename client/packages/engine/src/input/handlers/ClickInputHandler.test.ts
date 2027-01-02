import type { AppContext } from '../../AppContext';
import type { PlayerService } from '../../services/PlayerService';
import { ClickInputHandler } from './ClickInputHandler';

const LEFT = 0;
const RIGHT = 2;

describe('ClickInputHandler', () => {
  const shortcut = {
    fireShortcut: jest.fn(),
    updateShortcut: jest.fn((_buttonNumber: number) => undefined),
    endShortcut: jest.fn((buttonNumber: number) => ({ executorId: `e${buttonNumber}`, startTime: Date.now() })),
  };
  const select = {
    getCurrentSelectedEntity: () => ({ currentPosition: { x: 1, y: 2, z: 3 } }),
    getCurrentSelectedBlock: () => null,
  };
  const emitShortcutEnded = jest.fn();
  const player = {
    getPosition: () => ({ x: 0, y: 0, z: 0 }),
    getPlayerEntity: () => ({}),
    getMovementState: () => 'WALK',
    cameraService: { getRotation: () => ({ x: 0, y: 0, z: 0 }) },
    emitShortcutEnded,
  } as unknown as PlayerService;
  let handler: ClickInputHandler;

  const ended = () => shortcut.endShortcut.mock.calls.map((call) => call[0]);

  beforeEach(() => {
    jest.clearAllMocks();
    handler = new ClickInputHandler(player, { services: { shortcut, select, network: {} } } as unknown as AppContext);
  });

  it('ends each hand when its own button is released', () => {
    handler.activate(LEFT);
    handler.activate(RIGHT);

    handler.deactivate(RIGHT);
    expect(ended()).toEqual([RIGHT]);
    expect(handler.isActive()).toBe(true);
    handler.update(0.1);
    expect(shortcut.updateShortcut.mock.calls.map((call) => call[0])).toEqual([LEFT]);

    handler.deactivate(LEFT);
    expect(ended()).toEqual([RIGHT, LEFT]);
    expect(emitShortcutEnded).toHaveBeenLastCalledWith(
      expect.objectContaining({ shortcutNr: LEFT, shortcutKey: 'click0', executorId: 'e0' })
    );
    expect(handler.isActive()).toBe(false);
  });

  it('ends all hands when the mouse is set free', () => {
    handler.activate(LEFT);
    handler.activate(RIGHT);

    handler.deactivate();

    expect(ended()).toEqual([LEFT, RIGHT]);
    expect(handler.isActive()).toBe(false);
  });

  it('ignores a button that is not pressed', () => {
    handler.activate(LEFT);

    handler.deactivate(RIGHT);

    expect(ended()).toEqual([]);
    expect(handler.isActive()).toBe(true);
  });
});
