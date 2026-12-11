package com.societix.onboarding.internal;

import java.nio.ByteBuffer;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.societix.common.api.ValidationException;
import com.societix.onboarding.api.ImportLimits;

/**
 * Minimal RFC 4180 reader for the import files (task 39.2): comma separated, double-quote quoting
 * with {@code ""} escapes, CRLF or LF line ends, optional UTF-8 BOM. Blank lines are skipped. The
 * input is decoded strictly as UTF-8 and bounded by {@link ImportLimits}. Error messages never
 * echo file content.
 */
final class CsvParser {

    /** A parsed data row; {@code line} is the 1-based line on which the record starts. */
    record Row(int line, List<String> cells) {
    }

    /** Lower-cased, trimmed header names and the data rows. */
    record Table(List<String> header, List<Row> rows) {
    }

    private CsvParser() {
    }

    static Table parse(byte[] content) {
        String text = decode(content);
        List<List<String>> records = new ArrayList<>();
        List<Integer> lines = new ArrayList<>();
        StringBuilder cell = new StringBuilder();
        List<String> current = new ArrayList<>();
        boolean quoted = false;
        boolean cellStarted = false;
        int line = 1;
        int recordLine = 1;
        int n = text.length();
        for (int i = 0; i < n; i++) {
            char c = text.charAt(i);
            if (quoted) {
                if (c == '"') {
                    if (i + 1 < n && text.charAt(i + 1) == '"') {
                        cell.append('"');
                        i++;
                    } else {
                        quoted = false;
                    }
                } else {
                    if (c == '\n') {
                        line++;
                    }
                    cell.append(c);
                }
            } else if (c == '"' && cell.length() == 0 && !cellStarted) {
                quoted = true;
                cellStarted = true;
            } else if (c == ',') {
                current.add(cell.toString());
                cell.setLength(0);
                cellStarted = false;
            } else if (c == '\r' || c == '\n') {
                if (c == '\r' && i + 1 < n && text.charAt(i + 1) == '\n') {
                    i++;
                }
                current.add(cell.toString());
                cell.setLength(0);
                cellStarted = false;
                addRecord(records, lines, current, recordLine);
                current = new ArrayList<>();
                line++;
                recordLine = line;
                if (records.size() > ImportLimits.MAX_ROWS + 1) {
                    throw tooManyRows();
                }
            } else {
                cell.append(c);
                cellStarted = true;
            }
        }
        if (quoted) {
            throw new ValidationException("file", "malformed", "The file has an unclosed quote.");
        }
        current.add(cell.toString());
        addRecord(records, lines, current, recordLine);
        if (records.isEmpty()) {
            throw new ValidationException("file", "empty", "The file has no header row.");
        }
        if (records.size() > ImportLimits.MAX_ROWS + 1) {
            throw tooManyRows();
        }
        List<String> header = records.get(0).stream().map(h -> h.trim().toLowerCase(Locale.ROOT)).toList();
        List<Row> rows = new ArrayList<>();
        for (int r = 1; r < records.size(); r++) {
            rows.add(new Row(lines.get(r), records.get(r)));
        }
        return new Table(header, rows);
    }

    private static void addRecord(List<List<String>> records, List<Integer> lines, List<String> cells, int line) {
        boolean blank = cells.stream().allMatch(String::isBlank);
        if (!blank) {
            records.add(cells);
            lines.add(line);
        }
    }

    private static ValidationException tooManyRows() {
        return new ValidationException("file", "too-many-rows",
                "The file has more than " + ImportLimits.MAX_ROWS + " rows. Split it into smaller files.");
    }

    private static String decode(byte[] content) {
        try {
            String s = StandardCharsets.UTF_8.newDecoder()
                    .onMalformedInput(CodingErrorAction.REPORT)
                    .onUnmappableCharacter(CodingErrorAction.REPORT)
                    .decode(ByteBuffer.wrap(content)).toString();
            if (s.indexOf('\0') >= 0) {
                throw new ValidationException("file", "not-text", "The file is not a text CSV file.");
            }
            return s.startsWith("\uFEFF") ? s.substring(1) : s;
        } catch (CharacterCodingException e) {
            throw new ValidationException("file", "encoding", "The file must be saved as UTF-8.");
        }
    }
}