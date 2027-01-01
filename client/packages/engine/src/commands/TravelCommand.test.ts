import { TravelCommand } from './TravelCommand';
import { showWorldSplashScreen } from '../utils/worldSplashScreen';

jest.mock('../utils/worldSplashScreen', () => ({ showWorldSplashScreen: jest.fn() }));

describe('TravelCommand', () => {
  const player = { entityId: 'player' };
  const teleport = jest.fn();
  const appContext = { services: { physics: { teleport, getEntity: () => player } } } as any;
  const command = new TravelCommand(appContext);

  beforeEach(() => jest.clearAllMocks());

  it('teleports the player behind the splash screen', () => {
    command.execute(['1', '60', '-2']);
    expect(showWorldSplashScreen).toHaveBeenCalledWith(appContext);
    expect(teleport).toHaveBeenCalledWith(player, expect.objectContaining({ x: 1, y: 60, z: -2 }));
  });

  it('shows no splash screen if the player cannot be moved, nothing would remove it', () => {
    expect(command.execute(['1', 'up', '2'])).toHaveProperty('error');
    expect(command.execute(['1', '2'])).toHaveProperty('error');
    expect(new TravelCommand({ services: {} } as any).execute(['1', '2', '3'])).toHaveProperty('error');
    expect(showWorldSplashScreen).not.toHaveBeenCalled();
  });
});
