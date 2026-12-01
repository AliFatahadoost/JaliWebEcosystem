package jaliwebengine.JaliDB.Instructions.Execution.Select.Support;

import jaliwebengine.JaliDB.Storage.DatabaseRecord;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution.SelectJoinProjectionResolver;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class SelectJoinResultProjector {

    public SelectJoinResultProjector() {
    }

    /**
     * Projects combined JOIN rows into DatabaseRecord results.
     *
     * Original JOIN rows are never modified.
     * NULL values from outer joins are preserved.
     */
    public List<DatabaseRecord> project(
            List<Map<String, String>> rows,
            List<SelectJoinProjectionResolver.Projection> projections
    ) {

        if (rows == null) {
            throw new IllegalArgumentException(
                    "JOIN rows cannot be null."
            );
        }

        if (projections == null || projections.isEmpty()) {
            throw new IllegalArgumentException(
                    "JOIN projections cannot be empty."
            );
        }

        List<DatabaseRecord> results =
                new ArrayList<>();

        for (Map<String, String> row : rows) {

            if (row == null) {
                continue;
            }

            Map<String, String> projectedValues =
                    new LinkedHashMap<>();

            for (SelectJoinProjectionResolver.Projection projection
                    : projections) {

                if (projection == null) {
                    throw new IllegalArgumentException(
                            "JOIN projection cannot be null."
                    );
                }

                String outputName =
                        projection.getOutputName();

                String columnKey =
                        projection.getColumnKey();

                if (!row.containsKey(columnKey)) {
                    throw new IllegalStateException(
                            "JOIN result is missing projected column: "
                                    + columnKey
                    );
                }

                projectedValues.put(
                        outputName,
                        row.get(columnKey)
                );
            }

            results.add(
                    new DatabaseRecord(projectedValues)
            );
        }

        return results;
    }
}