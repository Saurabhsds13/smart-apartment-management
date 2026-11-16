import { describe, expect, it } from 'vitest';
import { formatMoney, groupIndian, normalizeDecimal, toPaise } from './money';

describe('formatMoney', () => {
  it('uses lakh/crore grouping with two decimals', () => {
    expect(formatMoney('2500000')).toBe('\u20B925,00,000.00');
    expect(formatMoney('1234.5')).toBe('\u20B91,234.50');
    expect(formatMoney(0)).toBe('\u20B90.00');
    expect(formatMoney('999')).toBe('\u20B9999.00');
    expect(formatMoney('12345678.9')).toBe('\u20B91,23,45,678.90');
  });

  it('is exact beyond float precision', () => {
    expect(formatMoney('12345678901234567.89')).toBe('\u20B912,34,56,78,90,12,34,567.89');
  });

  it('accepts API numbers and renders negatives and invalid input', () => {
    expect(formatMoney(1500)).toBe('\u20B91,500.00');
    expect(formatMoney('-1234.5')).toBe('-\u20B91,234.50');
    expect(formatMoney('abc')).toBe('\u2014');
    expect(formatMoney(null)).toBe('\u2014');
  });
});

describe('decimal parsing', () => {
  it('rounds extra decimals half-up and keeps two', () => {
    expect(normalizeDecimal('1.005')).toBe('1.01');
    expect(normalizeDecimal('1.004')).toBe('1.00');
    expect(normalizeDecimal('7')).toBe('7.00');
    expect(toPaise('1e3')).toBeNull();
  });

  it('groups digits Indian style', () => {
    expect(groupIndian('1000')).toBe('1,000');
    expect(groupIndian('100000')).toBe('1,00,000');
  });
});
