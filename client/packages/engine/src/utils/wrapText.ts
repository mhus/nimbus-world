/**
 * Breaks a text into lines of at most maxLetters, between the words. A word that is longer gets a line of its own.
 */
export function wrapText(text: string, maxLetters: number): string[] {
  const lines: string[] = [];
  let line = '';
  for (const word of text.split(/\s+/).filter(Boolean)) {
    if (line && line.length + 1 + word.length > maxLetters) {
      lines.push(line);
      line = word;
    } else {
      line = line ? `${line} ${word}` : word;
    }
  }
  if (line) {
    lines.push(line);
  }
  return lines;
}
