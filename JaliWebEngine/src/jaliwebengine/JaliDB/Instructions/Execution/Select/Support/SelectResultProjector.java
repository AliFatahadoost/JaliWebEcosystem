package jaliwebengine.JaliDB.Instructions.Execution.Select.Support;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SelectResultProjector {

    public SelectResultProjector() {
    }

    /**
     * Projects the requested columns from a collection of records.
     *
     * Original records are never modified.
     *
     * Projection columns are validated once per operation,
     * rather than once for every record.
     */
    public List<DatabaseRecord> project(
            List<DatabaseRecord> records,
            List<String> selectedColumns
    ) {

        if (records == null) {
            throw new IllegalArgumentException(
                    "Records cannot be null."
            );
        }

        if (selectedColumns == null || selectedColumns.isEmpty()) {
            throw new IllegalArgumentException(
                    "Selected columns cannot be empty."
            );
        }

        /*
         * Validate projection columns once.
         */
        for (String columnName : selectedColumns) {

            if (columnName == null || columnName.isBlank()) {
                throw new IllegalArgumentException(
                        "Selected column name cannot be empty."
                );
            }
        }

        /*
         * Pre-size the result collection.
         */
        List<DatabaseRecord> result =
                new ArrayList<>(records.size());

        /*
         * Calculate a suitable initial map capacity
         * to reduce resizing during projection.
         */
        int mapCapacity = Math.max(
                1,
                (int) (selectedColumns.size() / 0.75f) + 1
        );

        for (DatabaseRecord record : records) {

            if (record == null) {
                continue;
            }

            Map<String, String> projectedValues =
                    new LinkedHashMap<>(mapCapacity);

            for (String columnName : selectedColumns) {

                projectedValues.put(
                        columnName,
                        record.getValue(columnName)
                );
            }

            result.add(
                    new DatabaseRecord(projectedValues)
            );
        }

        return result;
    }

    /**
     * Projects a single record.
     */
    public DatabaseRecord project(
            DatabaseRecord record,
            List<String> selectedColumns
    ) {

        if (record == null) {
            throw new IllegalArgumentException(
                    "Record cannot be null."
            );
        }

        List<DatabaseRecord> projected =
                project(
                        List.of(record),
                        selectedColumns
                );

        return projected.get(0);
    }
}