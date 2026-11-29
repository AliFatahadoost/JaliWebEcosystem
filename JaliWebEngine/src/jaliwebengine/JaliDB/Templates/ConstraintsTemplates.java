package jaliwebengine.JaliDB.Templates;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

public class ConstraintsTemplates {

    public final HashMap<String, ColumnTemplates> columnNames;

    public final ConstraintsEnum constraint;

    private final int startingIndex;
    private final int countIndexBy;

    private final String checkExpression;
    private final String relatedToTable;

    public enum ConstraintsEnum {

        NotNull("not null"),
        AutoIncrement("identity"),
        Unique("unique"),
        PrimaryKey("primary key"),
        Related("related"),
        Check("check");

        private final String syntaxName;

        ConstraintsEnum(String syntaxName) {
            this.syntaxName = syntaxName;
        }

        public String getName() {
            return syntaxName;
        }

        private static ConstraintsEnum getConstraintByName(
                String name
        ) {

            if (name == null || name.isBlank()) {
                throw new IllegalArgumentException(
                        "Constraint name cannot be empty."
                );
            }

            for (ConstraintsEnum value : values()) {
                if (value.syntaxName.equalsIgnoreCase(name.trim())) {
                    return value;
                }
            }

            throw new IllegalArgumentException(
                    "Unknown constraint: " + name
            );
        }
    }

    /*
     * Constructor for single-column constraints:
     *
     * NOT NULL
     * IDENTITY (default: 1, 1)
     * UNIQUE
     * PRIMARY KEY
     */
    public ConstraintsTemplates(
            String constraintName,
            ColumnTemplates column
    ) {

        this.constraint =
                ConstraintsEnum.getConstraintByName(constraintName);

        validateColumn(column);

        if (constraint == ConstraintsEnum.Check
                || constraint == ConstraintsEnum.Related) {

            throw new IllegalArgumentException(
                    constraint.getName()
                    + " requires additional parameters."
            );
        }

        this.columnNames = new LinkedHashMap<>();

        addColumn(column);

        this.startingIndex = 1;
        this.countIndexBy = 1;

        this.checkExpression = null;
        this.relatedToTable = null;
    }

    /*
     * Constructor for AUTO_INCREMENT.
     *
     * Example:
     * new ConstraintsTemplates("identity", column, 100, 5)
     *
     * Generates:
     * 100, 105, 110, 115...
     */
    public ConstraintsTemplates(
            String constraintName,
            ColumnTemplates column,
            int startingIndex,
            int countIndexBy
    ) {

        this.constraint =
                ConstraintsEnum.getConstraintByName(constraintName);

        if (constraint != ConstraintsEnum.AutoIncrement) {
            throw new IllegalArgumentException(
                    "This constructor only supports AUTO_INCREMENT."
            );
        }

        validateColumn(column);

        if (countIndexBy <= 0) {
            throw new IllegalArgumentException(
                    "Auto increment step must be greater than zero."
            );
        }

        this.columnNames = new LinkedHashMap<>();

        addColumn(column);

        this.startingIndex = startingIndex;
        this.countIndexBy = countIndexBy;

        this.checkExpression = null;
        this.relatedToTable = null;
    }

    /*
     * Constructor for multi-column UNIQUE.
     *
     * Example:
     * UNIQUE(first_name, last_name)
     */
    public ConstraintsTemplates(
            String constraintName,
            HashMap<String, ColumnTemplates> columns
    ) {

        this.constraint =
                ConstraintsEnum.getConstraintByName(constraintName);

        if (constraint != ConstraintsEnum.Unique) {
            throw new IllegalArgumentException(
                    "Only UNIQUE supports multiple columns."
            );
        }

        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "UNIQUE requires at least one column."
            );
        }

        this.columnNames = new LinkedHashMap<>();

        for (ColumnTemplates column : columns.values()) {
            addColumn(column);
        }

        this.startingIndex = 1;
        this.countIndexBy = 1;

        this.checkExpression = null;
        this.relatedToTable = null;
    }

    /*
     * Constructor for CHECK.
     *
     * The expression is stored here.
     * Expression parsing and evaluation will be handled
     * by the query/compiler system later.
     *
     * Example:
     * CHECK(age > 18)
     */
    public ConstraintsTemplates(
            String constraintName,
            HashMap<String, ColumnTemplates> columns,
            String checkExpression
    ) {

        this.constraint =
                ConstraintsEnum.getConstraintByName(constraintName);

        if (constraint != ConstraintsEnum.Check) {
            throw new IllegalArgumentException(
                    "This constructor only supports CHECK."
            );
        }

        if (columns == null || columns.isEmpty()) {
            throw new IllegalArgumentException(
                    "CHECK requires at least one associated column."
            );
        }

        if (checkExpression == null || checkExpression.isBlank()) {
            throw new IllegalArgumentException(
                    "CHECK expression cannot be empty."
            );
        }

        this.columnNames = new LinkedHashMap<>();

        for (ColumnTemplates column : columns.values()) {
            addColumn(column);
        }

        this.checkExpression = checkExpression.trim();

        this.startingIndex = 1;
        this.countIndexBy = 1;

        this.relatedToTable = null;
    }

    /*
     * Constructor for RELATED.
     *
     * The referenced table name is stored.
     * Relationship validation will be implemented
     * when the database relationship system is developed.
     */
    public ConstraintsTemplates(
            String constraintName,
            ColumnTemplates column,
            String relatedToTable
    ) {

        this.constraint =
                ConstraintsEnum.getConstraintByName(constraintName);

        if (constraint != ConstraintsEnum.Related) {
            throw new IllegalArgumentException(
                    "This constructor only supports RELATED."
            );
        }

        validateColumn(column);

        if (relatedToTable == null || relatedToTable.isBlank()) {
            throw new IllegalArgumentException(
                    "Related table name cannot be empty."
            );
        }

        this.columnNames = new LinkedHashMap<>();

        addColumn(column);

        this.relatedToTable = relatedToTable.trim();

        this.startingIndex = 1;
        this.countIndexBy = 1;

        this.checkExpression = null;
    }

    private void validateColumn(ColumnTemplates column) {

        if (column == null) {
            throw new IllegalArgumentException(
                    "Constraint column cannot be null."
            );
        }

        if (column.columnName == null
                || column.columnName.isBlank()) {

            throw new IllegalArgumentException(
                    "Constraint column name cannot be empty."
            );
        }
    }

    private void addColumn(ColumnTemplates column) {

        validateColumn(column);

        String normalizedName =
                column.columnName.trim().toLowerCase();

        if (columnNames.containsKey(normalizedName)) {
            throw new IllegalArgumentException(
                    "Duplicate column in constraint: "
                    + column.columnName
            );
        }

        columnNames.put(normalizedName, column);
    }

    public int getStartingIndex() {
        return startingIndex;
    }

    public int getCountIndexBy() {
        return countIndexBy;
    }

    public String getCheckExpression() {
        return checkExpression;
    }

    public String getRelatedToTable() {
        return relatedToTable;
    }

    public boolean isAutoIncrement() {
        return constraint == ConstraintsEnum.AutoIncrement;
    }

    public boolean isPrimaryKey() {
        return constraint == ConstraintsEnum.PrimaryKey;
    }

    public boolean impliesNotNull() {
        return constraint == ConstraintsEnum.PrimaryKey;
    }

    public boolean impliesUnique() {
        return constraint == ConstraintsEnum.PrimaryKey;
    }

    public List<ColumnTemplates> getColumns() {

        return Collections.unmodifiableList(
                new ArrayList<>(columnNames.values())
        );
    }

    /*
     * Produces a deterministic metadata representation.
     *
     * This is a description of the constraint, not the
     * final binary storage format.
     */
    @Override
    public String toString() {

        StringBuilder result = new StringBuilder();

        result.append(constraint.getName());
        result.append("(");

        boolean first = true;

        // Sorting ensures stable output regardless of HashMap order.
        Map<String, ColumnTemplates> sortedColumns =
                new TreeMap<>(columnNames);

        for (ColumnTemplates column : sortedColumns.values()) {

            if (!first) {
                result.append(", ");
            }

            result.append(column.columnName);
            first = false;
        }

        result.append(")");

        if (isAutoIncrement()) {
            result.append(" START ")
                  .append(startingIndex)
                  .append(" STEP ")
                  .append(countIndexBy);
        }

        if (constraint == ConstraintsEnum.Check) {
            result.append(" EXPRESSION ")
                  .append(checkExpression);
        }

        if (constraint == ConstraintsEnum.Related) {
            result.append(" REFERENCES ")
                  .append(relatedToTable);
        }

        return result.toString();
    }
}