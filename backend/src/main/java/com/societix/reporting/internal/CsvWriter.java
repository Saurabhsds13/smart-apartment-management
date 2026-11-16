package com.societix.reporting.internal;

import java.util.List;

/**
 * Minimal, RFC-4180-correct CSV serializer used by the reporting module's export endpoints
 * (task 31.2; Req 1.9, 14.1). It is intentionally tiny and dependency-free — the report CSVs are
 * flat tables of strings — but it is careful about the two things that bite CSV producers:
 *
 * <ol>
 *   <li><strong>Quoting (RFC 4180).</strong> A field is wrapped in double quotes when it contains a
 *       comma, a double quote, or a line break; any embedded double quote is doubled. Records are
 *       separated by CRLF ({@code \r\n}) and the output ends with a trailing CRLF.</li>
 *   <li><strong>Formula-injection hardening (Req 14 safe exports).</strong> A spreadsheet treats a
 *       cell that begins with {@code = + - @}, or a leading tab/carriage return, as a formula. Such
 *       a value is defused by prefixing a single quote {@code '} before it is CSV-quoted, so the
 *       spreadsheet shows the literal text and never evaluates it. The guard is applied to the raw
 *       value, so a defused field that also needs quoting is still quoted correctly.</li>
 * </ol>
 *
 * <p>The class only emits a well-formed table; it never inspects tenant scope. Scope is enforced
 * upstream by the report service (a CSV can only contain the current Society's rows, Req 1.9/14.1).
 */
final class CsvWriter {

    private static final String CRLF = "\r\n";

    private final StringBuilder out = new StringBuilder();

    /** Appends one record (header or data row) and a trailing CRLF. */
    CsvWriter writeRow(List<String> fields) {
        for (int i = 0; i < fields.size(); i++) {
            if (i > 0) {
                out.append(',');
            }
            out.append(encodeField(fields.get(i)));
        }
        out.append(CRLF);
        return this;
    }

    /** The accumulated CSV text. */
    String toCsv() {
        return out.toString();
    }

    /**
     * Encodes one field: applies the formula-injection guard, then RFC-4180 quoting. A {@code null}
     * field is written as an empty string.
     */
    static String encodeField(String raw) {
        String value = raw == null ? "" : raw;
        value = defuseFormula(value);
        boolean mustQuote = value.indexOf(',') >= 0
                || value.indexOf('"') >= 0
                || value.indexOf('\n') >= 0
                || value.indexOf('\r') >= 0;
        if (!mustQuote) {
            return value;
        }
        return '"' + value.replace("\"", "\"\"") + '"';
    }

    /**
     * Prefixes a single quote when the value would be interpreted as a formula by a spreadsheet:
     * a leading {@code = + - @}, tab, or carriage return. Empty values are left unchanged.
     */
    private static String defuseFormula(String value) {
        if (value.isEmpty()) {
            return value;
        }
        char first = value.charAt(0);
        if (first == '=' || first == '+' || first == '-' || first == '@'
                || first == '\t' || first == '\r') {
            return "'" + value;
        }
        return value;
    }
}
