package jaliwebengine.JaliDB.Storage;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

public final class DatabaseRecord {

    private final LinkedHashMap<String, String> values;


    /*
     * Creates an empty record.
     */
    public DatabaseRecord() {

        this.values = new LinkedHashMap<>();
    }


    /*
     * Creates a record using existing column values.
     */
    public DatabaseRecord(Map<String, String> initialValues) {

        if (initialValues == null) {
            throw new IllegalArgumentException(
                    "Initial values cannot be null."
            );
        }

        this.values = new LinkedHashMap<>();

        for (Map.Entry<String, String> entry : initialValues.entrySet()) {

            setValue(entry.getKey(), entry.getValue());
        }
    }


    /*
     * Inserts or updates a column value.
     *
     * A null value represents SQL NULL.
     */
    public void setValue(String columnName, String value) {

        String normalizedName = normalizeColumnName(columnName);

        values.put(normalizedName, value);
    }


    /*
     * Retrieves a column value.
     */
    public String getValue(String columnName) {

        String normalizedName = normalizeColumnName(columnName);

        if (!values.containsKey(normalizedName)) {

            throw new IllegalArgumentException(
                    "Column does not exist in this record: "
                            + columnName
            );
        }

        return values.get(normalizedName);
    }


    /*
     * Checks whether a column exists.
     */
    public boolean containsColumn(String columnName) {

        String normalizedName = normalizeColumnName(columnName);

        return values.containsKey(normalizedName);
    }


    /*
     * Returns the number of columns.
     */
    public int getColumnCount() {

        return values.size();
    }


    /*
     * Returns all column names and values.
     *
     * The returned map cannot modify this record.
     */
    public Map<String, String> getValues() {

        return Collections.unmodifiableMap(
                new LinkedHashMap<>(values)
        );
    }


    /*
     * Normalizes column names.
     */
    private String normalizeColumnName(String columnName) {

        if (columnName == null || columnName.isBlank()) {

            throw new IllegalArgumentException(
                    "Column name cannot be empty."
            );
        }

        return columnName.strip().toLowerCase(Locale.ROOT);
    }


    @Override
    public String toString() {

        return values.toString();
    }
}