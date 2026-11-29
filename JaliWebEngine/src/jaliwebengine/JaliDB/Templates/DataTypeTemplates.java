package jaliwebengine.JaliDB.Templates;

import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.ResolverStyle;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class DataTypeTemplates {

    DataTypeEnum type;
    int byteSize;
    int precision;

    private enum DataTypeEnum {

        Numeric("Numeric", 8),
        Text("Text", 255),
        Decimal("Decimal", 8),
        Date("Date", 10),
        Time("Time", 8),
        DateTime("DateTime", 19),
        DataFile("DataFile", -1),
        Boolean("boolean", 1);

        private final String syntaxName;
        private final int defaultByteSize;

        DataTypeEnum(String syntaxName, int defaultByteSize) {
            this.syntaxName = syntaxName;
            this.defaultByteSize = defaultByteSize;
        }
    }

    private static final Pattern TYPE_PATTERN =
            Pattern.compile(
                    "^\\s*([a-zA-Z]+)\\s*(?:\\(\\s*(\\d+)\\s*(?:,\\s*(\\d+)\\s*)?\\))?\\s*$"
            );

    private static final Pattern INTEGER_PATTERN =
            Pattern.compile("^[+-]?\\d+$");

    private static final Pattern DECIMAL_PATTERN =
            Pattern.compile("^[+-]?\\d+(?:\\.\\d+)?$");

    private static final DateTimeFormatter DATE_FORMAT =
            new DateTimeFormatterBuilder()
                    .appendPattern("uuuu-MM-dd")
                    .toFormatter(Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);

    private static final DateTimeFormatter TIME_FORMAT =
            new DateTimeFormatterBuilder()
                    .appendPattern("HH:mm:ss")
                    .toFormatter(Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);

    private static final DateTimeFormatter DATETIME_FORMAT =
            new DateTimeFormatterBuilder()
                    .appendPattern("uuuu-MM-dd HH:mm:ss")
                    .toFormatter(Locale.ROOT)
                    .withResolverStyle(ResolverStyle.STRICT);

    private DataTypeTemplates() {
    }

    /*
     * Loads a data type from its metadata representation.
     *
     * Examples:
     * Numeric(10)
     * Text(255)
     * Decimal(10,2)
     * Date
     * Boolean
     * DataFile
     */
    public static DataTypeTemplates loadDataTypeFromMetaData(
            String metaData
    ) throws Exception {

        if (metaData == null || metaData.isBlank()) {
            throw new IllegalArgumentException(
                    "Data type metadata cannot be empty."
            );
        }

        Matcher matcher = TYPE_PATTERN.matcher(metaData);

        if (!matcher.matches()) {
            throw new IllegalArgumentException(
                    "Invalid data type metadata: " + metaData
            );
        }

        String typeName = matcher.group(1);
        String byteSizeText = matcher.group(2);
        String precisionText = matcher.group(3);

        if (byteSizeText == null) {
            return getDataTypeObj(typeName);
        }

        int byteSize = Integer.parseInt(byteSizeText);

        if (precisionText != null) {
            int precision = Integer.parseInt(precisionText);

            return getDataTypeObj(
                    typeName,
                    byteSize,
                    precision
            );
        }

        return getDataTypeObj(typeName, byteSize);
    }

    /*
     * Checks whether a supplied value can be stored
     * using this data type.
     *
     * The string "null" is accepted here.
     * NOT NULL enforcement belongs to constraints.
     */
    public boolean canDataBeStoredInMe(String data) {

        if (data == null) {
            return false;
        }

        if (data.equalsIgnoreCase("null")) {
            return true;
        }

        try {

            switch (type) {

                case DataFile:
                    return true;

                case Boolean:
                    return data.equalsIgnoreCase("true")
                            || data.equalsIgnoreCase("false")
                            || data.equals("0")
                            || data.equals("1");

                case Text:
                    return isValidText(data);

                case Numeric:
                    return isValidNumeric(data);

                case Decimal:
                    return isValidDecimal(data);

                case Date:
                    return isValidDate(data);

                case Time:
                    return isValidTime(data);

                case DateTime:
                    return isValidDateTime(data);

                default:
                    return false;
            }

        } catch (Exception e) {
            return false;
        }
    }

    private boolean isValidText(String data) {

        if (!data.startsWith("`") || !data.endsWith("`")) {
            return false;
        }

        if (data.length() < 2) {
            return false;
        }

        int actualByteSize =
                data.getBytes(StandardCharsets.UTF_8).length;

        return actualByteSize <= byteSize;
    }

    private boolean isValidNumeric(String data) {

        if (!INTEGER_PATTERN.matcher(data).matches()) {
            return false;
        }

        if (data.length() > byteSize) {
            return false;
        }

        try {
            new BigInteger(data);
            return true;
        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean isValidDecimal(String data) {

        if (!DECIMAL_PATTERN.matcher(data).matches()) {
            return false;
        }

        if (data.length() > byteSize) {
            return false;
        }

        try {

            BigDecimal value = new BigDecimal(data);

            int actualPrecision =
                    Math.max(0, value.stripTrailingZeros().scale());

            return actualPrecision <= precision;

        } catch (NumberFormatException e) {
            return false;
        }
    }

    private boolean isValidDate(String data) {

        if (data.length() != 10) {
            return false;
        }

        try {
            LocalDate.parse(data, DATE_FORMAT);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isValidTime(String data) {

        if (data.length() != 8) {
            return false;
        }

        try {
            LocalTime.parse(data, TIME_FORMAT);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    private boolean isValidDateTime(String data) {

        if (data.length() != 19) {
            return false;
        }

        try {
            LocalDateTime.parse(data, DATETIME_FORMAT);
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public String getName() {
        return type.syntaxName;
    }

    public int getByteSize() throws Exception {

        if (type != DataTypeEnum.DataFile) {
            return byteSize;
        }

        throw new Exception(
                "DataFile does not have a predefined byte size."
        );
    }

    public int getprecision() throws Exception {

        if (type == DataTypeEnum.Decimal) {
            return precision;
        }

        throw new Exception(
                "This data type does not have decimal precision."
        );
    }

    public boolean isVariableLength() {
        return type == DataTypeEnum.DataFile;
    }

    public boolean isNumeric() {
        return type == DataTypeEnum.Numeric
                || type == DataTypeEnum.Decimal;
    }

    public boolean isText() {
        return type == DataTypeEnum.Text;
    }

    public boolean isBoolean() {
        return type == DataTypeEnum.Boolean;
    }

    /*
     * Creates a data type using its default size.
     */
    public static DataTypeTemplates getDataTypeObj(
            String dataTypeName
    ) throws Exception {

        DataTypeTemplates dataType = new DataTypeTemplates();

        dataType.type = getTypeByName(dataTypeName);
        dataType.byteSize = dataType.type.defaultByteSize;

        if (dataType.type == DataTypeEnum.Decimal) {
            dataType.precision = 2;
        } else {
            dataType.precision = -1;
        }

        return dataType;
    }

    /*
     * Creates a data type with a custom byte size.
     */
    public static DataTypeTemplates getDataTypeObj(
            String dataTypeName,
            int byteSize
    ) throws Exception {

        DataTypeTemplates dataType = new DataTypeTemplates();

        dataType.type = getTypeByName(dataTypeName);

        if (dataType.type == DataTypeEnum.Date
                || dataType.type == DataTypeEnum.DateTime
                || dataType.type == DataTypeEnum.Time
                || dataType.type == DataTypeEnum.DataFile
                || dataType.type == DataTypeEnum.Boolean) {

            throw new IllegalArgumentException(
                    "This data type does not support a custom byte size."
            );
        }

        if (byteSize < 1) {
            throw new IllegalArgumentException(
                    "Byte size must be greater than zero."
            );
        }

        dataType.byteSize = byteSize;

        if (dataType.type == DataTypeEnum.Decimal) {
            dataType.precision = 2;

            if (dataType.precision > byteSize - 2) {
                throw new IllegalArgumentException(
                        "Byte size is too small for the default decimal precision."
                );
            }

        } else {
            dataType.precision = -1;
        }

        return dataType;
    }

    /*
     * Creates a Decimal data type with custom size
     * and decimal precision.
     */
    public static DataTypeTemplates getDataTypeObj(
            String dataTypeName,
            int byteSize,
            int precision
    ) throws Exception {

        DataTypeTemplates dataType = new DataTypeTemplates();

        dataType.type = getTypeByName(dataTypeName);

        if (dataType.type != DataTypeEnum.Decimal) {
            throw new IllegalArgumentException(
                    "Custom precision is only supported by Decimal."
            );
        }

        if (byteSize < 1) {
            throw new IllegalArgumentException(
                    "Byte size must be greater than zero."
            );
        }

        if (precision < 1) {
            throw new IllegalArgumentException(
                    "Decimal precision must be greater than zero."
            );
        }

        if (precision > byteSize - 2) {
            throw new IllegalArgumentException(
                    "Decimal precision is too large for the specified byte size."
            );
        }

        dataType.byteSize = byteSize;
        dataType.precision = precision;

        return dataType;
    }

    private static DataTypeEnum getTypeByName(
            String name
    ) throws Exception {

        if (name == null || name.isBlank()) {
            throw new IllegalArgumentException(
                    "Data type name cannot be empty."
            );
        }

        for (DataTypeEnum type : DataTypeEnum.values()) {

            if (type.syntaxName.equalsIgnoreCase(name.trim())) {
                return type;
            }
        }

        throw new IllegalArgumentException(
                "Unknown data type: " + name
        );
    }

    @Override
    public String toString() {
        return genMetaData();
    }

    /*
     * Generates the canonical metadata representation.
     */
    public String genMetaData() {

        if (type == DataTypeEnum.Decimal) {
            return type.syntaxName
                    + "(" + byteSize
                    + "," + precision + ")";
        }

        if (type == DataTypeEnum.Date
                || type == DataTypeEnum.DateTime
                || type == DataTypeEnum.Time
                || type == DataTypeEnum.DataFile
                || type == DataTypeEnum.Boolean) {

            return type.syntaxName;
        }

        return type.syntaxName + "(" + byteSize + ")";
    }
}