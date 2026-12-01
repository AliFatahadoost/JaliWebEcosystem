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

        List<DatabaseRecord> result =
                new ArrayList<>();

        for (DatabaseRecord record : records) {

            if (record == null) {
                continue;
            }

            Map<String, String> projectedValues =
                    new LinkedHashMap<>();

            for (String columnName : selectedColumns) {

                if (columnName == null || columnName.isBlank()) {
                    throw new IllegalArgumentException(
                            "Selected column name cannot be empty."
                    );
                }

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