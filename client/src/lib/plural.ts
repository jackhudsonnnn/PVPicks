/** "1 ticket", "3 tickets": the count with its noun, plural unless it's exactly one. */
export const plural = (count: number, noun: string, nouns = `${noun}s`) =>
  `${count} ${count === 1 ? noun : nouns}`;
