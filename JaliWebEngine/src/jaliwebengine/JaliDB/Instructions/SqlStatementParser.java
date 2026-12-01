package jaliwebengine.JaliDB.Instructions;

import jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlParserUtils;
import jaliwebengine.JaliDB.Instructions.Parsing.Support.SqlStatementValidator;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.AlterStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.CreateStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.DeleteStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.DropStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.InsertStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.TruncateStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.UpdateStatementParser;
import jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select.SelectStatementParser;

import java.util.Locale;

public class SqlStatementParser {

    // ---------------------------------------------------------
    // STATEMENT TYPES
    // ---------------------------------------------------------

    public enum StatementType {
        CREATE_DATABASE,
        DROP_DATABASE,
        CREATE_TABLE,
        DROP_TABLE,
        TRUNCATE_TABLE,
        ALTER_TABLE,
        INSERT,
        UPDATE,
        DELETE,
        SELECT
    }

    public enum AlterOperation {
        ADD_COLUMN,
        DROP_COLUMN
    }


    // ---------------------------------------------------------
    // STATEMENT PARSERS
    // ---------------------------------------------------------

    private final CreateStatementParser createParser;
    private final DropStatementParser dropParser;
    private final InsertStatementParser insertParser;
    private final UpdateStatementParser updateParser;
    private final DeleteStatementParser deleteParser;
    private final TruncateStatementParser truncateParser;
    private final AlterStatementParser alterParser;
    private final SelectStatementParser selectParser;


    // ---------------------------------------------------------
    // CONSTRUCTOR
    // ---------------------------------------------------------

    public SqlStatementParser() {

        this.createParser = new CreateStatementParser();
        this.dropParser = new DropStatementParser();
        this.insertParser = new InsertStatementParser();
        this.updateParser = new UpdateStatementParser();
        this.deleteParser = new DeleteStatementParser();
        this.truncateParser = new TruncateStatementParser();
        this.alterParser = new AlterStatementParser();
        this.selectParser = new SelectStatementParser();
    }


    // ---------------------------------------------------------
    // MAIN PARSING ENTRY POINT
    // ---------------------------------------------------------

    public ParsedStatement parse(String sql) throws Exception {

        if (sql == null || sql.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        String input = sql.strip();

        // Validate the complete SQL statement first.
        SqlStatementValidator.validateStatementEnvelope(input);

        // Remove the optional trailing semicolon.
        String statement = SqlParserUtils.removeTrailingSemicolon(
                input
        );

        if (statement.isBlank()) {
            throw new IllegalArgumentException(
                    "SQL statement cannot be empty."
            );
        }

        String keyword = SqlParserUtils.readFirstKeyword(
                statement
        ).toUpperCase(Locale.ROOT);

        jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement result;

        switch (keyword) {

            case "CREATE":
                result = createParser.parse(statement);
                break;

            case "DROP":
                result = dropParser.parse(statement);
                break;

            case "INSERT":
                result = insertParser.parse(statement);
                break;

            case "UPDATE":
                result = updateParser.parse(statement);
                break;

            case "DELETE":
                result = deleteParser.parse(statement);
                break;

            case "TRUNCATE":
                result = truncateParser.parse(statement);
                break;

            case "ALTER":
                result = alterParser.parse(statement);
                break;

            case "SELECT":
                result = selectParser.parse(statement);
                break;

            default:
                throw new IllegalArgumentException(
                        "Unsupported SQL statement: " + keyword
                );
        }

        return new SqlStatementParser.ParsedStatement(result);
    }


    // ---------------------------------------------------------
    // BACKWARD-COMPATIBILITY RESULT TYPE
    // ---------------------------------------------------------

    /**
     * Compatibility wrapper for existing code that references
     * SqlStatementParser.ParsedStatement.
     *
     * The actual parsed statement implementation now lives in
     * the standalone Parsing.ParsedStatement class.
     */
    @Deprecated
    public static final class ParsedStatement
            extends jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement {

        private ParsedStatement(
                jaliwebengine.JaliDB.Instructions.Parsing.ParsedStatement source
        ) {
            super(source);
        }
    }
}