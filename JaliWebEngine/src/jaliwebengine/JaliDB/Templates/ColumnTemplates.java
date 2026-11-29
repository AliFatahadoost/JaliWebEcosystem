package jaliwebengine.JaliDB.Templates;

public class ColumnTemplates {

    /*
     * Package-private final fields preserve compatibility
     * with the other template classes.
     */
    final String columnName;
    final DataTypeTemplates type;

    public ColumnTemplates(
            String columnName,
            DataTypeTemplates type
    ) {

        if (columnName == null || columnName.isBlank()) {
            throw new IllegalArgumentException(
                    "Column name cannot be empty."
            );
        }

        if (type == null) {
            throw new IllegalArgumentException(
                    "Column data type cannot be null."
            );
        }

        this.columnName = columnName.trim();
        this.type = type;
    }

    /*
     * Returns the column name.
     */
    public String getColumnName() {
        return columnName;
    }

    /*
     * Returns the column's data type.
     */
    public DataTypeTemplates getDataType() {
        return type;
    }

    /*
     * Returns the column's byte size.
     *
     * DataFile returns -1 because it is variable-length.
     */
    public int getColumnByteSize() {
        return type.byteSize;
    }

    /*
     * Identifies columns that do not have a fixed byte size.
     */
    public boolean isVariableLength() {
        return type.isVariableLength();
    }

    /*
     * Checks whether a value can be stored in this column's type.
     */
    public boolean canStoreValue(String value) {
        return type.canDataBeStoredInMe(value);
    }

    @Override
    public String toString() {
        return columnName + " " + type.genMetaData();
    }
}