package com.societix.onboarding.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import com.societix.common.api.ValidationException;
import com.societix.onboarding.api.ImportLimits;

@DisplayName("CSV parser for data import")
class CsvParserTest {

    private static CsvParser.Table parse(String s) {
        return CsvParser.parse(s.getBytes(StandardCharsets.UTF_8));
    }

    @Test
    void readsQuotedCellsEscapedQuotesBomAndCrlf() {
        CsvParser.Table t = parse("\uFEFFBuilding, Flat\r\n\"Tower, A\",\"10\"\"1\"\r\n\r\nB,202\n");
        assertThat(t.header()).containsExactly("building", "flat");
        assertThat(t.rows()).hasSize(2);
        assertThat(t.rows().get(0).cells()).containsExactly("Tower, A", "10\"1");
        assertThat(t.rows().get(0).line()).isEqualTo(2);
        assertThat(t.rows().get(1).line()).isEqualTo(4);
    }

    @Test
    void quotedCellMaySpanLines() {
        CsvParser.Table t = parse("building,flat\n\"A\nB\",1\nC,2\n");
        assertThat(t.rows().get(0).cells()).isEqualTo(List.of("A\nB", "1"));
        assertThat(t.rows().get(1).line()).isEqualTo(4);
    }

    @Test
    void rejectsUnclosedQuoteNonUtf8AndEmptyInput() {
        assertThatThrownBy(() -> parse("building,flat\n\"A,1\n")).isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> CsvParser.parse(new byte[] {'a', ',', (byte) 0xC3, (byte) 0x28}))
                .isInstanceOf(ValidationException.class);
        assertThatThrownBy(() -> parse("\n\n")).isInstanceOf(ValidationException.class);
    }

    @Test
    void rejectsMoreThanMaxRows() {
        StringBuilder sb = new StringBuilder("building,flat\n");
        for (int i = 0; i <= ImportLimits.MAX_ROWS; i++) {
            sb.append("A,").append(i).append('\n');
        }
        assertThatThrownBy(() -> parse(sb.toString()))
                .isInstanceOf(ValidationException.class)
                .satisfies(e -> assertThat(((ValidationException) e).getFieldErrors().get(0).code())
                        .isEqualTo("too-many-rows"));
    }
}