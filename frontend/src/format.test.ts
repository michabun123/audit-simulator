import { describe, expect, it } from 'vitest';
import { aiShare, highlight, money, threshold } from './format';

describe('format helpers', () => {
  it('formats money in shekels', () => {
    expect(money(12000000)).toBe('12,000,000 ₪');
    expect(money(null)).toBe('');
  });

  it('reads the threshold parameter', () => {
    expect(threshold({ turnoverThreshold: 10000000 })).toBe(10000000);
    expect(threshold(undefined)).toBe(0);
  });

  it('highlights the quoted evidence, tolerant to whitespace', () => {
    const parts = highlight('Date: 1.1.2024\n\nIn previous years   the owner was a party.', 'In previous years the owner was a party.');
    expect(parts.filter(p => p.mark).map(p => p.text)).toEqual(['In previous years the owner was a party.']);
  });

  it('returns the text unmarked without a quote', () => {
    expect(highlight('abc', null)).toEqual([{ text: 'abc', mark: false }]);
  });

  it('expresses AI usage as share of files', () => {
    expect(aiShare(7, 2)).toBe('29%');
    expect(aiShare(100, 3)).toBe('3.0%');
    expect(aiShare(100000, 12)).toBe('<0.1%');
    expect(aiShare(0, 0)).toBe('0%');
  });
});
