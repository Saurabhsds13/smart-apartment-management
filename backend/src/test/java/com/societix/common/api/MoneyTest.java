package com.societix.common.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** Unit tests for {@link Money} (task 23.1; Req 22.1-22.4, 22.6). */
class MoneyTest {

    private static BigDecimal bd(String s) {
        return new BigDecimal(s);
    }

    private static List<BigDecimal> bds(String... s) {
        return Arrays.stream(s).map(BigDecimal::new).toList();
    }

    @Nested
    @DisplayName("constants")
    class Constants {
        @Test
        @DisplayName("intermediate precision is 34 digits HALF_UP (not the JDK's HALF_EVEN DECIMAL128)")
        void intermediate() {
            assertThat(Money.INTERMEDIATE.getPrecision()).isEqualTo(34);
            assertThat(Money.INTERMEDIATE.getRoundingMode()).isEqualTo(RoundingMode.HALF_UP);
            assertThat(Money.ROUNDING).isEqualTo(RoundingMode.HALF_UP);
            assertThat(Money.ZERO).isEqualTo(bd("0.00"));
        }

        @Test
        @DisplayName("no public API accepts or returns double/float (Req 22.2)")
        void noBinaryFloatingPointApi() {
            for (Method m : Money.class.getDeclaredMethods()) {
                if (!Modifier.isPublic(m.getModifiers())) {
                    continue;
                }
                assertThat(m.getReturnType()).as(m.getName()).isNotIn(double.class, float.class, Double.class, Float.class);
                assertThat(m.getParameterTypes()).as(m.getName())
                        .doesNotContain(double.class, float.class, Double.class, Float.class);
            }
        }
    }

    @Nested
    @DisplayName("validation and parsing (reject, never round)")
    class Validation {
        @Test
        void acceptsWholePaisaAtScale2() {
            assertThat(Money.requireWholePaisa("amount", bd("10"), true)).isEqualTo(bd("10.00"));
            assertThat(Money.requireWholePaisa("amount", bd("10.5"), true)).isEqualTo(bd("10.50"));
            assertThat(Money.requireWholePaisa("amount", bd("10.500"), true)).isEqualTo(bd("10.50"));
            assertThat(Money.requireWholePaisa("amount", bd("-3.21"), true)).isEqualTo(bd("-3.21"));
        }

        @Test
        void rejectsSubPaisa() {
            assertThatThrownBy(() -> Money.requireWholePaisa("amount", bd("0.005"), true))
                    .isInstanceOfSatisfying(ValidationException.class, e -> assertThat(e.getFieldErrors())
                            .singleElement().satisfies(fe -> {
                                assertThat(fe.field()).isEqualTo("amount");
                                assertThat(fe.code()).isEqualTo("whole-paisa");
                            }));
            assertThat(Money.isWholePaisa(bd("1.001"))).isFalse();
            assertThat(Money.isWholePaisa(bd("1.010"))).isTrue();
        }

        @Test
        void nullHandlingAndRange() {
            assertThat(Money.requireWholePaisa("x", null, false)).isNull();
            assertThatThrownBy(() -> Money.requireWholePaisa("x", null, true))
                    .isInstanceOf(ValidationException.class).hasMessageContaining("required");
            assertThat(Money.requireWholePaisa("x", bd("99999999999999999.99"), true)).isNotNull();
            assertThatThrownBy(() -> Money.requireWholePaisa("x", bd("100000000000000000"), true))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.getFieldErrors().get(0).code()).isEqualTo("range"));
        }

        @Test
        void parsesDecimalStrings() {
            assertThat(Money.parse("amount", "1234.5")).isEqualTo(bd("1234.50"));
            assertThat(Money.parse("amount", " -10 ")).isEqualTo(bd("-10.00"));
            assertThat(Money.parse("amount", ".75")).isEqualTo(bd("0.75"));
            assertThat(Money.parse("amount", "+3.")).isEqualTo(bd("3.00"));
        }

        @ParameterizedTest
        @ValueSource(strings = {"", "  ", "abc", "1,000.00", "\u20B9100", "1e3", "NaN", "1.2.3", "--1"})
        void rejectsMalformedStrings(String text) {
            assertThatThrownBy(() -> Money.parse("amount", text)).isInstanceOf(ValidationException.class);
        }

        @Test
        void parseRejectsSubPaisaWithoutRounding() {
            assertThatThrownBy(() -> Money.parse("amount", "10.005"))
                    .isInstanceOfSatisfying(ValidationException.class,
                            e -> assertThat(e.getFieldErrors().get(0).code()).isEqualTo("whole-paisa"));
            assertThatThrownBy(() -> Money.parse("amount", null)).isInstanceOf(ValidationException.class);
        }
    }

    @Nested
    @DisplayName("intermediate arithmetic and single rounding boundary")
    class Arithmetic {
        @Test
        @DisplayName("intermediate results are not rounded to paisa")
        void intermediateKeepsPrecision() {
            BigDecimal third = Money.divide(bd("100"), bd("3"));
            assertThat(third.precision()).isEqualTo(34);
            assertThat(third.toPlainString()).startsWith("33.33333333333333333333333333333333");
            assertThat(Money.multiply(bd("2.345"), bd("1.5"))).isEqualByComparingTo("3.5175");
            assertThat(Money.add(bd("0.1"), bd("0.2"))).isEqualByComparingTo("0.3");
            assertThat(Money.subtract(bd("0.3"), bd("0.1"))).isEqualByComparingTo("0.2");
        }

        @Test
        @DisplayName("rounding once at the end differs from rounding mid-calculation, as designed")
        void singleRoundingBoundary() {
            // 3 × (10 ÷ 3): rounded once → 10.00; rounding the intermediate first would give 9.99.
            BigDecimal once = Money.roundLine(Money.multiply(Money.divide(bd("10"), bd("3")), bd("3")));
            assertThat(once).isEqualTo(bd("10.00"));
        }

        @Test
        void shareMultipliesBeforeDividing() {
            // 1000 × 333 ÷ 999 = 333.333…  → 333.33
            assertThat(Money.roundLine(Money.share(bd("1000"), bd("333"), bd("999")))).isEqualTo(bd("333.33"));
            assertThatThrownBy(() -> Money.share(bd("1"), bd("1"), BigDecimal.ZERO))
                    .isInstanceOf(ArithmeticException.class);
            assertThatThrownBy(() -> Money.divide(bd("1"), bd("0.00"))).isInstanceOf(ArithmeticException.class);
        }

        @ParameterizedTest
        @CsvSource({
                "1.005, 1.01", "1.004999, 1.00", "2.675, 2.68", "-1.005, -1.01",
                "-1.004, -1.00", "0.0049, 0.00", "7, 7.00", "12.3, 12.30"})
        @DisplayName("roundLine is HALF_UP to scale 2 (Req 22.3)")
        void roundLineHalfUp(String in, String expected) {
            BigDecimal r = Money.roundLine(bd(in));
            assertThat(r).isEqualTo(bd(expected));
            assertThat(r.scale()).isEqualTo(2);
        }

        @Test
        void sumLinesIsExactAtScale2() {
            assertThat(Money.sumLines(bds("0.10", "0.20", "0.3"))).isEqualTo(bd("0.60"));
            assertThat(Money.sumLines(List.of())).isEqualTo(bd("0.00"));
            assertThatThrownBy(() -> Money.sumLines(bds("1.00", "0.001")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("allocation (deterministic residual paisa)")
    class Allocation {
        @Test
        void equalSplitDistributesResidualToLowestIndex() {
            assertThat(Money.allocateEqually(bd("100.00"), 3)).containsExactly(bd("33.34"), bd("33.33"), bd("33.33"));
            assertThat(Money.allocateEqually(bd("0.02"), 3)).containsExactly(bd("0.01"), bd("0.01"), bd("0.00"));
            assertThat(Money.allocateEqually(bd("90"), 3)).containsExactly(bd("30.00"), bd("30.00"), bd("30.00"));
        }

        @Test
        void equalSplitOfNegativeStillReconciles() {
            List<BigDecimal> parts = Money.allocateEqually(bd("-100.00"), 3);
            assertThat(Money.sumLines(parts)).isEqualTo(bd("-100.00"));
            assertThat(parts).containsExactly(bd("-33.33"), bd("-33.33"), bd("-33.34"));
        }

        @Test
        void equalSplitRejectsBadInput() {
            assertThatThrownBy(() -> Money.allocateEqually(bd("1"), 0)).isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.allocateEqually(bd("1.001"), 2)).isInstanceOf(IllegalArgumentException.class);
        }

        @Test
        void proportionalSplitUsesLargestRemainder() {
            // Areas 1:1:1 of 100.00 → remainders equal → residual to lowest index.
            assertThat(Money.allocateProportionally(bd("100.00"), bds("1", "1", "1")))
                    .containsExactly(bd("33.34"), bd("33.33"), bd("33.33"));
            // 10.00 over 1:2:3 → 1.666…, 3.333…, 5.00 → floors 1.66, 3.33, 5.00; residual 0.01 to idx 0.
            assertThat(Money.allocateProportionally(bd("10.00"), bds("1", "2", "3")))
                    .containsExactly(bd("1.67"), bd("3.33"), bd("5.00"));
            // Decimal weights with mixed scales; zero weight gets zero.
            List<BigDecimal> parts = Money.allocateProportionally(bd("1000.00"), bds("850.5", "1200", "0", "640.25"));
            assertThat(Money.sumLines(parts)).isEqualTo(bd("1000.00"));
            assertThat(parts.get(2)).isEqualTo(bd("0.00"));
            assertThat(parts).allSatisfy(p -> assertThat(p.scale()).isEqualTo(2));
        }

        @Test
        void proportionalSplitRejectsBadInput() {
            assertThatThrownBy(() -> Money.allocateProportionally(bd("1"), List.of()))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.allocateProportionally(bd("1"), bds("0", "0")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.allocateProportionally(bd("1"), bds("1", "-1")))
                    .isInstanceOf(IllegalArgumentException.class);
            assertThatThrownBy(() -> Money.allocateProportionally(bd("-1"), bds("1")))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }

    @Nested
    @DisplayName("INR formatting (Req 22.6)")
    class Formatting {
        @ParameterizedTest
        @CsvSource(delimiter = '|', value = {
                "0|\u20B90.00",
                "0.5|\u20B90.50",
                "999.99|\u20B9999.99",
                "1000|\u20B91,000.00",
                "1234.5|\u20B91,234.50",
                "100000|\u20B91,00,000.00",
                "2500000|\u20B925,00,000.00",
                "1234567.89|\u20B912,34,567.89",
                "123456789012.34|\u20B91,23,45,67,89,012.34",
                "-1234.5|-\u20B91,234.50",
                "-0.004|\u20B90.00",
                "10.005|\u20B910.01"})
        void formatsWithIndianGrouping(String in, String expected) {
            assertThat(Money.formatInr(bd(in))).isEqualTo(expected);
        }

        @Test
        @DisplayName("independent of the JVM default locale")
        void localeIndependent() {
            Locale original = Locale.getDefault();
            try {
                Locale.setDefault(Locale.GERMANY);
                assertThat(Money.formatInr(bd("1234567.89"))).isEqualTo("\u20B912,34,567.89");
            } finally {
                Locale.setDefault(original);
            }
        }
    }
}
