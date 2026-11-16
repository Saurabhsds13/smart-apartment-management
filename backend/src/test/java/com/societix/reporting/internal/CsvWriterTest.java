package com.societix.reporting.internal;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Unit tests for the RFC-4180 CSV writer and its injection guard (task 31.2; Req 1.9, 14.1). */
class CsvWriterTest {

    @Test
    @DisplayName("a plain field is written verbatim and not quoted")
    void plainField() {
        assertThat(CsvWriter.encodeField("A-101")).isEqualTo("A-101");
        assertThat(CsvWriter.encodeField("1234.50")).isEqualTo("1234.50");
    }

    @Test
    @DisplayName("a null field becomes an empty string")
    void nullField() {
        assertThat(CsvWriter.encodeField(null)).isEmpty();
    }

    @Test
    @DisplayName("a field containing a comma is wrapped in double quotes")
    void commaIsQuoted() {
        assertThat(CsvWriter.encodeField("Tower A, East")).isEqualTo("\"Tower A, East\"");
    }

    @Test
    @DisplayName("an embedded double quote is doubled and the field is quoted")
    void quoteIsDoubled() {
        assertThat(CsvWriter.encodeField("say \"hi\"")).isEqualTo("\"say \"\"hi\"\"\"");
    }

    @Test
    @DisplayName("a field containing a newline or carriage return is quoted")
    void newlineIsQuoted() {
        assertThat(CsvWriter.encodeField("line1\nline2")).isEqualTo("\"line1\nline2\"");
        // A leading CR is first defused (formula guard) and then quoted.
        assertThat(CsvWriter.encodeField("a\rb")).isEqualTo("\"a\rb\"");
    }

    @Test
    @DisplayName("formula-injection guard prefixes a quote before =, +, -, @")
    void formulaGuard() {
        assertThat(CsvWriter.encodeField("=1+1")).isEqualTo("'=1+1");
        assertThat(CsvWriter.encodeField("+1")).isEqualTo("'+1");
        assertThat(CsvWriter.encodeField("-1")).isEqualTo("'-1");
        assertThat(CsvWriter.encodeField("@SUM(A1)")).isEqualTo("'@SUM(A1)");
    }

    @Test
    @DisplayName("a defused field that also needs quoting is both defused and quoted")
    void defuseAndQuote() {
        assertThat(CsvWriter.encodeField("=cmd,danger")).isEqualTo("\"'=cmd,danger\"");
    }

    @Test
    @DisplayName("rows are CRLF-terminated and comma-separated")
    void rowsAreCrlfTerminated() {
        String csv = new CsvWriter()
                .writeRow(List.of("a", "b", "c"))
                .writeRow(List.of("1", "2", "3"))
                .toCsv();
        assertThat(csv).isEqualTo("a,b,c\r\n1,2,3\r\n");
    }
}
