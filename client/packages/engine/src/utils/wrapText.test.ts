import { wrapText } from './wrapText';

describe('wrapText', () => {
  it('breaks between the words', () => {
    expect(wrapText('This village belongs to us', 12)).toEqual(['This village', 'belongs to', 'us']);
  });

  it('keeps long words in one piece', () => {
    expect(wrapText('the Leuchtfeuerwache comes', 8)).toEqual(['the', 'Leuchtfeuerwache', 'comes']);
  });

  it('has no lines without words', () => {
    expect(wrapText('  ', 8)).toEqual([]);
  });
});
