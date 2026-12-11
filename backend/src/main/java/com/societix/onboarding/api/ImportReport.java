package com.societix.onboarding.api;

import java.util.List;

/**
 * Outcome of validating a CSV file without changing any data.
 *
 * @param kind the file kind
 * @param totalRows data rows read (header excluded)
 * @param validRows rows with no error
 * @param errors row errors, at most {@link ImportLimits#MAX_REPORTED_ERRORS}
 * @param errorsTruncated whether more errors exist than are listed
 * @param willCreateBuildings buildings the import would create (FLATS only)
 * @param willCreateRecords flats or associations the import would create
 */
public record ImportReport(
        ImportKind kind,
        int totalRows,
        int validRows,
        List<RowError> errors,
        boolean errorsTruncated,
        int willCreateBuildings,
        int willCreateRecords) {

    /** Whether the file can be committed. */
    public boolean committable() {
        return totalRows > 0 && errors.isEmpty() && !errorsTruncated;
    }

    /**
     * One problem in one row. {@code row} is the 1-based CSV line number (the header is line 1),
     * and the message never echoes the cell value.
     */
    public record RowError(int row, String column, String code, String message) {
    }
}