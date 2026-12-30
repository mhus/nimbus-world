import { QuestsCommand } from './QuestsCommand';

describe('QuestsCommand', () => {
  const showQuests = jest.fn();
  const command = new QuestsCommand({ services: { notification: { showQuests } } } as any);

  beforeEach(() => showQuests.mockClear());

  it('shows each quest with its target', () => {
    command.execute(['The key', 'Find it', 'The wolf', 'Kill it']);
    expect(showQuests).toHaveBeenCalledWith([
      { title: 'The key', target: 'Find it' },
      { title: 'The wolf', target: 'Kill it' },
    ]);
  });

  it('shows no quest without parameters', () => {
    command.execute([]);
    expect(showQuests).toHaveBeenCalledWith([]);
  });

  it('rejects a quest without a target', () => {
    expect(command.execute(['The key'])).toHaveProperty('error');
    expect(showQuests).not.toHaveBeenCalled();
  });
});
