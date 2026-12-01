package jaliwebengine.JaliDB.Instructions.Execution.Select.Resolution;

import jaliwebengine.JaliDB.Templates.ColumnTemplates;
import jaliwebengine.JaliDB.Instructions.JaliInstruction;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public final class SelectColumnResolver {

    public SelectColumnResolver() {
    }

    public List<String> resolveSelectedColumns(
            JaliInstruction instruction,
            List<ColumnTemplates> tableColumns
    ) {

        if (instruction == null) {
            throw new IllegalArgumentException(
                    "Instruction cannot be null."
            );
        }

        if (tableColumns == null) {
            throw new IllegalArgumentException(
                    "Table columns cannot be null."
            );
        }

        String countText =
                instruction.getArgument("columnCount");

        if (countText == null) {
            throw new IllegalArgumentException(
                    "Missing SELECT column count."
            );
        }

        int columnCount;

        try {
            columnCount = Integer.parseInt(countText);
        } catch (NumberFormatException exception) {
            throw new IllegalArgumentException(
                    "Invalid SELECT column count.",
                    exception
            );
        }

        if (columnCount <= 0 || columnCount > 10000) {
            throw new IllegalArgumentException(
                    "SELECT requires at least one valid column."
            );
        }

        Map<String, String> actualColumnNames =
                new LinkedHashMap<>();

        for (ColumnTemplates column : tableColumns) {

            String columnName = column.getColumnName();

            actualColumnNames.put(
                    columnName.toLowerCase(Locale.ROOT),
                    columnName
            );
        }

        List<String> selectedColumns =
                new ArrayList<>();

        boolean selectAll = false;

        for (int i = 0; i < columnCount; i++) {

            String requestedColumn =
                    instruction.getArgument("column." + i);

            if (requestedColumn == null
                    || requestedColumn.isBlank()) {

                throw new IllegalArgumentException(
                        "Missing SELECT column at position " + i
                );
            }

            requestedColumn = requestedColumn.strip();

            if (requestedColumn.equals("*")) {

                if (columnCount != 1) {
                    throw new IllegalArgumentException(
                            "SELECT * cannot be combined with "
                                    + "other columns."
                    );
                }

                selectAll = true;
                break;
            }

            String actualColumn = actualColumnNames.get(
                    requestedColumn.toLowerCase(Locale.ROOT)
            );

            if (actualColumn == null) {
                throw new IllegalArgumentException(
                        "Unknown SELECT column: " + requestedColumn
                );
            }

            if (isSystemColumn(actualColumn)) {
                throw new IllegalArgumentException(
                        "System columns cannot be selected: "
                                + requestedColumn
                );
            }

            for (String existing : selectedColumns) {

                if (existing.equalsIgnoreCase(actualColumn)) {
                    throw new IllegalArgumentException(
                            "Duplicate SELECT column: "
                                    + requestedColumn
                    );
                }
            }

            selectedColumns.add(actualColumn);
        }

        if (selectAll) {

            for (ColumnTemplates column : tableColumns) {

                String columnName = column.getColumnName();

                if (!isSystemColumn(columnName)) {
                    selectedColumns.add(columnName);
                }
            }
        }

        if (selectedColumns.isEmpty()) {
            throw new IllegalArgumentException(
                    "SELECT does not contain any selectable columns."
            );
        }

        return selectedColumns;
    }

    private boolean isSystemColumn(String columnName) {

        return columnName.toLowerCase(Locale.ROOT)
                .startsWith("system_made_");
    }
}