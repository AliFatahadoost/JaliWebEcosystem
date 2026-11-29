package jaliwebengine.JaliDB.Instructions;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Objects;

public class SqlInstructionPipeline {

    private final InstructionParameterEncoder parameterEncoder;
    private final SqlStatementParser statementParser;
    private final SqlInstructionBuilder instructionBuilder;
    private final SqlInstructionValidator instructionValidator;

    public SqlInstructionPipeline() {

        this.parameterEncoder = new InstructionParameterEncoder();
        this.statementParser = new SqlStatementParser();
        this.instructionBuilder = new SqlInstructionBuilder();
        this.instructionValidator = new SqlInstructionValidator();
    }

    // ---------------------------------------------------------
    // COMPILATION WITHOUT DATABASE CONTEXT
    // ---------------------------------------------------------

    public JaliInstruction compile(String sql) throws Exception {

        return compileInternal(
                sql,
                Collections.emptyList(),
                null
        );
    }

    public JaliInstruction compile(
            String sql,
            String... parameters
    ) throws Exception {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        return compileInternal(
                sql,
                Arrays.asList(parameters),
                null
        );
    }

    public JaliInstruction compile(
            String sql,
            List<String> parameters
    ) throws Exception {

        return compileInternal(
                sql,
                parameters,
                null
        );
    }

    // ---------------------------------------------------------
    // COMPILATION WITH EXPLICIT DATABASE CONTEXT
    // ---------------------------------------------------------

    public JaliInstruction compileInDatabase(
            String sql,
            String databaseName
    ) throws Exception {

        return compileInternal(
                sql,
                Collections.emptyList(),
                databaseName
        );
    }

    public JaliInstruction compileInDatabase(
            String sql,
            String databaseName,
            String... parameters
    ) throws Exception {

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        return compileInternal(
                sql,
                Arrays.asList(parameters),
                databaseName
        );
    }

    public JaliInstruction compileInDatabase(
            String sql,
            List<String> parameters,
            String databaseName
    ) throws Exception {

        return compileInternal(
                sql,
                parameters,
                databaseName
        );
    }

    // ---------------------------------------------------------
    // INTERNAL COMPILATION PIPELINE
    // ---------------------------------------------------------

    private JaliInstruction compileInternal(
            String sql,
            List<String> parameters,
            String databaseName
    ) throws Exception {

        Objects.requireNonNull(
                sql,
                "SQL cannot be null."
        );

        Objects.requireNonNull(
                parameters,
                "Parameters cannot be null."
        );

        // Validate database context when supplied.
        if (databaseName != null && databaseName.isBlank()) {

            throw new IllegalArgumentException(
                    "Database context cannot be blank."
            );
        }

        // Stage 1: Encode user-supplied parameters.
        InstructionParameterEncoder.EncodedQuery encodedQuery =
                parameterEncoder.encode(sql, parameters);

        String encodedSql = encodedQuery.getEncodedSql();

        List<String> encodedParameters =
                encodedQuery.getParameters();

        // Stage 2: Parse the encoded SQL statement.
        SqlStatementParser.ParsedStatement parsedStatement =
                statementParser.parse(encodedSql);

        // Stage 3: Require database context for table operations.
        requireDatabaseContext(
                parsedStatement,
                databaseName
        );

        // Stage 4: Build the instruction with its database context.
        JaliInstruction instruction =
                instructionBuilder.build(
                        parsedStatement,
                        encodedParameters,
                        databaseName
                );

        // Stage 5: Validate the resulting instruction.
        instructionValidator.validate(instruction);

        return instruction;
    }

    // ---------------------------------------------------------
    // DATABASE CONTEXT VALIDATION
    // ---------------------------------------------------------

    private void requireDatabaseContext(
            SqlStatementParser.ParsedStatement statement,
            String databaseName
    ) {

        switch (statement.getType()) {

            case CREATE_DATABASE:
            case DROP_DATABASE:

                // These statements identify their own database.
                return;

            default:

                if (databaseName == null
                        || databaseName.isBlank()) {

                    throw new IllegalArgumentException(
                            "A database context is required for "
                                    + statement.getType()
                                    + " operations."
                    );
                }
        }
    }

    // ---------------------------------------------------------
    // COMPILATION CHECKS
    // ---------------------------------------------------------

    public boolean canCompile(String sql) {

        try {
            compile(sql);
            return true;

        } catch (Exception exception) {
            return false;
        }
    }

    public boolean canCompile(
            String sql,
            List<String> parameters
    ) {

        try {
            compile(sql, parameters);
            return true;

        } catch (Exception exception) {
            return false;
        }
    }

    public boolean canCompileInDatabase(
            String sql,
            String databaseName
    ) {

        try {
            compileInDatabase(sql, databaseName);
            return true;

        } catch (Exception exception) {
            return false;
        }
    }

    // ---------------------------------------------------------
    // COMPONENT ACCESSORS
    // ---------------------------------------------------------

    public InstructionParameterEncoder getParameterEncoder() {
        return parameterEncoder;
    }

    public SqlStatementParser getStatementParser() {
        return statementParser;
    }

    public SqlInstructionBuilder getInstructionBuilder() {
        return instructionBuilder;
    }

    public SqlInstructionValidator getInstructionValidator() {
        return instructionValidator;
    }
}