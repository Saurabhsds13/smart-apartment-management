package com.societix.common.api;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Shared INR monetary arithmetic (Req 22.1-22.4, 22.6, RD5, RD6; design.md "Monetary Arithmetic").
 *
 * <h2>Representation</h2>
 * All money is {@link BigDecimal}; a <em>monetary amount</em> is a whole number of paisa held at
 * scale 2 (Req 22.1). Binary floating point is never used: this class exposes no {@code double}
 * or {@code float} API and values enter only as {@code BigDecimal} or decimal {@code String}
 * (Req 22.2).
 *
 * <h2>Intermediate precision and rounding boundary (Req 22.4)</h2>
 * <ul>
 *   <li><b>Intermediate precision:</b> {@link #add}, {@link #subtract}, {@link #multiply},
 *       {@link #divide} and {@link #share} compute with {@link #INTERMEDIATE}
 *       = {@code MathContext(34, HALF_UP)} (DECIMAL128 precision with HALF_UP; note that the JDK's
 *       {@code MathContext.DECIMAL128} constant uses HALF_EVEN, so it is deliberately not used).
 *       Intermediate results are <em>not</em> rounded to paisa.</li>
 *   <li><b>Rounding boundary:</b> {@link #roundLine} rounds once, to scale 2 with
 *       {@link RoundingMode#HALF_UP}, and is applied once per invoice line (the final monetary
 *       output). Totals are formed with {@link #sumLines}, the exact sum of already-rounded lines,
 *       so {@code sum(lines) == total} holds exactly (Req 22.5).</li>
 *   <li><b>Allocation:</b> {@link #allocateEqually} and {@link #allocateProportionally} split an
 *       amount into whole-paisa parts that always sum exactly to the amount, distributing the
 *       residual paisa deterministically (largest remainder, ties to the lowest index).</li>
 * </ul>
 *
 * <h2>Validation</h2>
 * Caller-supplied amounts are validated, never rounded: a value with more than two significant
 * decimal places is rejected ({@link #requireWholePaisa}, {@link #parse}).
 *
 * <h2>Display (Req 22.6)</h2>
 * {@link #formatInr} renders {@code ₹} + Indian digit grouping + exactly two decimals, e.g.
 * {@code ₹12,34,567.89} and {@code -₹1,234.50}, independent of the JVM default locale.
 */
public final class Money {

    /** Scale of every monetary amount: two decimals, one paisa. */
    public static final int SCALE = 2;

    /** The single documented rounding policy for monetary outputs (Req 22.3, RD6). */
    public static final RoundingMode ROUNDING = RoundingMode.HALF_UP;

    /** Intermediate precision: 34 significant digits (DECIMAL128 precision), HALF_UP. */
    public static final MathContext INTERMEDIATE = new MathContext(34, RoundingMode.HALF_UP);

    /** Zero rupees at scale 2. */
    public static final BigDecimal ZERO = BigDecimal.ZERO.setScale(SCALE);

    /** NUMERIC(19,2): at most 17 integer digits. */
    public static final int MAX_INTEGER_DIGITS = 17;

    private static final char RUPEE = '\u20B9';

    private Money() {
    }

    // ---------------------------------------------------------------- validation / parsing

    /** True iff {@code value} is a whole number of paisa (at most two significant decimals). */
    public static boolean isWholePaisa(BigDecimal value) {
        Objects.requireNonNull(value, "value");
        return value.stripTrailingZeros().scale() <= SCALE;
    }

    /**
     * Rejects (never rounds) a value with more than two decimal places, i.e. not a whole number of
     * paisa (Req 8.2, 8.9, 9.2), or one that exceeds NUMERIC(19,2). Returns the value at scale 2.
     * Trailing zeros are not a rounding: {@code 10.500} is accepted as {@code 10.50}.
     *
     * @param field    request field name reported in the validation error
     * @param value    the caller-supplied amount, possibly {@code null}
     * @param required whether {@code null} is rejected (otherwise {@code null} is returned)
     * @throws ValidationException codes {@code required}, {@code whole-paisa}, {@code range}
     */
    public static BigDecimal requireWholePaisa(String field, BigDecimal value, boolean required) {
        if (value == null) {
            if (required) {
                throw new ValidationException(field, "required", "An amount is required.");
            }
            return null;
        }
        BigDecimal stripped = value.stripTrailingZeros();
        if (stripped.scale() > SCALE) {
            throw new ValidationException(field, "whole-paisa",
                    "Amount must be a whole number of paisa (at most 2 decimals).");
        }
        if (stripped.precision() - stripped.scale() > MAX_INTEGER_DIGITS) {
            throw new ValidationException(field, "range", "Amount is too large.");
        }
        return value.setScale(SCALE); // exact: scale <= 2, so no rounding can occur
    }

    /**
     * Parses a decimal string (e.g. {@code "1234.50"}, {@code "-10"}) into a scale-2 amount,
     * rejecting malformed text and sub-paisa values. Grouping separators, currency symbols and
     * exponents are not accepted.
     *
     * @throws ValidationException codes {@code required}, {@code format}, {@code whole-paisa},
     *                             {@code range}
     */
    public static BigDecimal parse(String field, String text) {
        if (text == null || text.isBlank()) {
            throw new ValidationException(field, "required", "An amount is required.");
        }
        String trimmed = text.strip();
        if (!trimmed.matches("[+-]?(\\d+(\\.\\d*)?|\\.\\d+)")) {
            throw new ValidationException(field, "format", "Amount must be a decimal number.");
        }
        return requireWholePaisa(field, new BigDecimal(trimmed), true);
    }

    // ---------------------------------------------------------------- intermediate arithmetic

    /** {@code a + b} at {@link #INTERMEDIATE} precision (not rounded to paisa). */
    public static BigDecimal add(BigDecimal a, BigDecimal b) {
        return nn(a, "a").add(nn(b, "b"), INTERMEDIATE);
    }

    /** {@code a - b} at {@link #INTERMEDIATE} precision (not rounded to paisa). */
    public static BigDecimal subtract(BigDecimal a, BigDecimal b) {
        return nn(a, "a").subtract(nn(b, "b"), INTERMEDIATE);
    }

    /** {@code a × b} at {@link #INTERMEDIATE} precision, e.g. {@code rate × area}. */
    public static BigDecimal multiply(BigDecimal a, BigDecimal b) {
        return nn(a, "a").multiply(nn(b, "b"), INTERMEDIATE);
    }

    /**
     * {@code dividend ÷ divisor} at {@link #INTERMEDIATE} precision.
     *
     * @throws ArithmeticException if {@code divisor} is zero
     */
    public static BigDecimal divide(BigDecimal dividend, BigDecimal divisor) {
        if (nn(divisor, "divisor").signum() == 0) {
            throw new ArithmeticException("Division by zero");
        }
        return nn(dividend, "dividend").divide(divisor, INTERMEDIATE);
    }

    /**
     * Proportional share {@code amount × part ÷ whole} at {@link #INTERMEDIATE} precision
     * (multiply first, so no significance is lost before the division).
     *
     * @throws ArithmeticException if {@code whole} is zero
     */
    public static BigDecimal share(BigDecimal amount, BigDecimal part, BigDecimal whole) {
        return divide(multiply(amount, part), whole);
    }

    // ---------------------------------------------------------------- rounding boundary

    /**
     * The single rounding boundary: rounds a computed line amount to scale 2 with HALF_UP
     * (Req 22.3). Apply once per line, never repeatedly mid-calculation.
     */
    public static BigDecimal roundLine(BigDecimal value) {
        return nn(value, "value").setScale(SCALE, ROUNDING);
    }

    /**
     * Exact sum of already-rounded line amounts, at scale 2 (Req 22.5). An empty collection sums
     * to {@link #ZERO}.
     *
     * @throws IllegalArgumentException if any line is {@code null} or not a whole number of paisa
     *                                  (lines must be passed through {@link #roundLine} first)
     */
    public static BigDecimal sumLines(Collection<BigDecimal> lines) {
        Objects.requireNonNull(lines, "lines");
        BigDecimal total = ZERO;
        for (BigDecimal line : lines) {
            if (line == null || !isWholePaisa(line)) {
                throw new IllegalArgumentException("Every line must be a whole number of paisa");
            }
            total = total.add(line); // exact: unlimited precision, scale <= 2
        }
        return total.setScale(SCALE);
    }

    // ---------------------------------------------------------------- allocation

    /**
     * Splits a whole-paisa {@code total} into {@code parts} whole-paisa amounts that sum exactly to
     * {@code total}. Each part is {@code floor(total / parts)} paisa; the residual paisa are given
     * one each to the first parts (lowest index first). Works for negative totals too.
     *
     * @throws IllegalArgumentException if {@code parts < 1} or {@code total} is not whole paisa
     */
    public static List<BigDecimal> allocateEqually(BigDecimal total, int parts) {
        if (parts < 1) {
            throw new IllegalArgumentException("parts must be >= 1");
        }
        BigInteger paisa = toPaisa(total);
        BigInteger n = BigInteger.valueOf(parts);
        BigInteger[] qr = paisa.divideAndRemainder(n);
        BigInteger base = qr[0];
        int residual = qr[1].intValue();
        if (residual < 0) { // floor division for negative totals
            base = base.subtract(BigInteger.ONE);
            residual += parts;
        }
        List<BigDecimal> out = new ArrayList<>(parts);
        for (int i = 0; i < parts; i++) {
            out.add(fromPaisa(i < residual ? base.add(BigInteger.ONE) : base));
        }
        return List.copyOf(out);
    }

    /**
     * Splits a non-negative whole-paisa {@code total} across non-negative {@code weights} (e.g.
     * flat areas) into whole-paisa parts that sum exactly to {@code total}, using the largest
     * remainder method: each part gets {@code floor(total × w ÷ Σw)} paisa (exact rational
     * arithmetic), then the residual paisa go one each to the parts with the largest fractional
     * remainder, ties broken by lowest index. Deterministic for identical inputs.
     *
     * @throws IllegalArgumentException if weights are empty, any weight is negative or null, all
     *                                  weights are zero, or {@code total} is negative / not whole
     *                                  paisa
     */
    public static List<BigDecimal> allocateProportionally(BigDecimal total, List<BigDecimal> weights) {
        BigInteger paisa = toPaisa(total);
        if (paisa.signum() < 0) {
            throw new IllegalArgumentException("total must be >= 0");
        }
        Objects.requireNonNull(weights, "weights");
        if (weights.isEmpty()) {
            throw new IllegalArgumentException("weights must not be empty");
        }
        // Scale all weights to integers with a common scale, so shares are exact rationals.
        int commonScale = 0;
        for (BigDecimal w : weights) {
            if (w == null || w.signum() < 0) {
                throw new IllegalArgumentException("weights must be non-null and >= 0");
            }
            commonScale = Math.max(commonScale, w.scale());
        }
        List<BigInteger> ints = new ArrayList<>(weights.size());
        BigInteger sum = BigInteger.ZERO;
        for (BigDecimal w : weights) {
            BigInteger i = w.setScale(commonScale).unscaledValue(); // exact: scale only grows
            ints.add(i);
            sum = sum.add(i);
        }
        if (sum.signum() == 0) {
            throw new IllegalArgumentException("weights must not all be zero");
        }
        int size = ints.size();
        BigInteger[] floors = new BigInteger[size];
        BigInteger[] remainders = new BigInteger[size];
        BigInteger allocated = BigInteger.ZERO;
        for (int i = 0; i < size; i++) {
            BigInteger[] qr = paisa.multiply(ints.get(i)).divideAndRemainder(sum);
            floors[i] = qr[0];
            remainders[i] = qr[1];
            allocated = allocated.add(qr[0]);
        }
        int residual = paisa.subtract(allocated).intValueExact(); // < size
        List<Integer> order = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            order.add(i);
        }
        order.sort(Comparator.<Integer, BigInteger>comparing(i -> remainders[i]).reversed()
                .thenComparing(Comparator.naturalOrder()));
        for (int k = 0; k < residual; k++) {
            int idx = order.get(k);
            floors[idx] = floors[idx].add(BigInteger.ONE);
        }
        List<BigDecimal> out = new ArrayList<>(size);
        for (BigInteger f : floors) {
            out.add(fromPaisa(f));
        }
        return List.copyOf(out);
    }

    // ---------------------------------------------------------------- display

    /**
     * Formats an amount for display in INR with exactly two decimals and Indian digit grouping
     * (Req 22.6): {@code ₹12,34,567.89}, {@code ₹0.00}, {@code -₹1,234.50}. The amount is passed
     * through {@link #roundLine} first, so a sub-paisa value is shown HALF_UP-rounded. Does not
     * depend on the JVM default locale.
     */
    public static String formatInr(BigDecimal amount) {
        BigDecimal rounded = roundLine(amount);
        String plain = rounded.abs().toPlainString(); // digits '.' two digits
        int dot = plain.indexOf('.');
        String integer = plain.substring(0, dot);
        String fraction = plain.substring(dot + 1);

        StringBuilder sb = new StringBuilder(plain.length() + integer.length() / 2 + 3);
        if (rounded.signum() < 0) {
            sb.append('-');
        }
        sb.append(RUPEE).append(groupIndian(integer)).append('.').append(fraction);
        return sb.toString();
    }

    /** Indian grouping: last three digits, then groups of two (12,34,567). */
    private static String groupIndian(String digits) {
        int len = digits.length();
        if (len <= 3) {
            return digits;
        }
        String head = digits.substring(0, len - 3);
        StringBuilder sb = new StringBuilder();
        int first = head.length() % 2;
        if (first == 1) {
            sb.append(head, 0, 1);
        }
        for (int i = first; i < head.length(); i += 2) {
            if (sb.length() > 0) {
                sb.append(',');
            }
            sb.append(head, i, i + 2);
        }
        return sb.append(',').append(digits, len - 3, len).toString();
    }

    // ---------------------------------------------------------------- helpers

    private static BigInteger toPaisa(BigDecimal amount) {
        nn(amount, "total");
        if (!isWholePaisa(amount)) {
            throw new IllegalArgumentException("total must be a whole number of paisa");
        }
        return amount.setScale(SCALE).unscaledValue();
    }

    private static BigDecimal fromPaisa(BigInteger paisa) {
        return new BigDecimal(paisa, SCALE);
    }

    private static BigDecimal nn(BigDecimal value, String name) {
        return Objects.requireNonNull(value, name);
    }
}
