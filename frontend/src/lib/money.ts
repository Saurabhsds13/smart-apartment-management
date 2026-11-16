/**
 * Exact money helpers working on decimal STRINGS (never binary floats), so a
 * BigDecimal amount from the API is shown and compared without rounding drift
 * (Req 22.1-22.6). The server stays authoritative; these are display and
 * pre-validation helpers.
 */

const RUPEE = '\u20B9';
const DECIMAL = /^(-)?(\d+)(?:\.(\d+))?$/;

/** A decimal value as it arrives from the API (JSON number) or a form (string). */
export type DecimalInput = string | number;

/**
 * Parses a decimal into whole paisa (a signed bigint), rounding HALF_UP on the
 * magnitude when it has more than two decimals. Returns null if it is not a plain
 * decimal (no exponent, no grouping, no sign other than a leading minus).
 */
export function toPaise(input: DecimalInput | null | undefined): bigint | null {
  if (input === null || input === undefined) return null;
  let text: string;
  if (typeof input === 'number') {
    if (!Number.isFinite(input)) return null;
    text = input.toFixed(2);
  } else {
    text = input.trim();
  }
  const m = DECIMAL.exec(text);
  if (!m) return null;
  const negative = m[1] === '-';
  const whole = m[2] ?? '0';
  const frac = m[3] ?? '';
  let digits: bigint;
  if (frac.length <= 2) {
    digits = BigInt(whole + frac.padEnd(2, '0'));
  } else {
    const cut = frac.length - 2;
    const all = BigInt(whole + frac);
    const base = 10n ** BigInt(cut);
    const q = all / base;
    const r = all % base;
    digits = r * 2n >= base ? q + 1n : q;
  }
  return negative ? -digits : digits;
}

/** Whole paisa to a plain two-decimal string, e.g. 123450n -> "1234.50". */
export function paiseToDecimal(paise: bigint): string {
  const negative = paise < 0n;
  const abs = negative ? -paise : paise;
  const s = abs.toString().padStart(3, '0');
  return `${negative ? '-' : ''}${s.slice(0, -2)}.${s.slice(-2)}`;
}

/** Normalizes an API/form decimal to a two-decimal string, or null when invalid. */
export function normalizeDecimal(input: DecimalInput | null | undefined): string | null {
  const p = toPaise(input);
  return p === null ? null : paiseToDecimal(p);
}

/** Indian digit grouping of an unsigned integer string: 2500000 -> "25,00,000". */
export function groupIndian(integerDigits: string): string {
  if (integerDigits.length <= 3) return integerDigits;
  const head = integerDigits.slice(0, -3);
  const tail = integerDigits.slice(-3);
  return `${head.replace(/\B(?=(\d{2})+(?!\d))/g, ',')},${tail}`;
}

/**
 * Formats an amount as INR with exactly two decimals and lakh/crore grouping,
 * computed on the decimal string so no precision is lost for large values.
 * A negative amount renders as "-" + symbol. Invalid input renders an em dash.
 */
export function formatMoney(input: DecimalInput | null | undefined): string {
  const p = toPaise(input);
  if (p === null) return '\u2014';
  const negative = p < 0n;
  const [whole = '0', frac = '00'] = paiseToDecimal(negative ? -p : p).split('.');
  return `${negative ? '-' : ''}${RUPEE}${groupIndian(whole)}.${frac}`;
}

/** Amount as a non-negative decimal string with at most two decimals (form validation). */
export const POSITIVE_AMOUNT_PATTERN = /^\d{1,17}(\.\d{1,2})?$/;
/** Signed amount (optional leading minus) with at most two decimals. */
export const SIGNED_AMOUNT_PATTERN = /^-?\d{1,17}(\.\d{1,2})?$/;
