import { formatMoney, normalizeDecimal } from '@/lib';
import type { ChargeRuleVersion } from './api';

/** "10% discount" / "\u20B9100.00 discount", or an em dash when none. */
export function discountText(v: Pick<ChargeRuleVersion, 'discountType' | 'discountValue'>): string {
  if (!v.discountType || v.discountValue === null || v.discountValue === undefined) return '\u2014';
  return v.discountType === 'PERCENT'
    ? `${normalizeDecimal(v.discountValue)?.replace(/\.00$/, '') ?? v.discountValue}% discount`
    : `${formatMoney(v.discountValue)} discount`;
}

/** "+\u20B9200.00 added" / "\u2212\u20B9200.00 deducted", or an em dash when none. */
export function adjustmentText(v: Pick<ChargeRuleVersion, 'adjustmentAmount'>): string {
  if (v.adjustmentAmount === null || v.adjustmentAmount === undefined) return '\u2014';
  const normalized = normalizeDecimal(v.adjustmentAmount) ?? '';
  const magnitude = formatMoney(normalized.replace('-', ''));
  return normalized.startsWith('-') ? `\u2212${magnitude} deducted` : `+${magnitude} added`;
}
