package jaliwebengine.JaliDB.Instructions.Execution.Select.Planning;

import jaliwebengine.JaliDB.Templates.ConstraintsTemplates;
import jaliwebengine.JaliDB.Templates.DataBaseTemplates;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Support.SelectRecordReader;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexLookupExecutor.LookupResult;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexLookupPlanner.IndexLookupPlan;

import java.util.List;

public final class SelectIndexAccessPlanner {

    private final SelectRecordReader recordReader;
    private final SelectIndexLookupPlanner lookupPlanner;

    public SelectIndexAccessPlanner(
            SelectRecordReader recordReader
    ) {

        if (recordReader == null) {
            throw new IllegalArgumentException(
                    "Record reader cannot be null."
            );
        }

        this.recordReader = recordReader;

        this.lookupPlanner =
                new SelectIndexLookupPlanner();
    }

    /**
     * Plans and executes safe unique-index lookups for a SELECT.
     *
     * The caller must still evaluate the complete WHERE
     * expression against the returned candidate records.
     *
     * Returns null when no usable index lookup exists.
     */
    public LookupResult execute(
            DataBaseTemplates database,
            String tableName,
            List<ConstraintsTemplates> constraints,
            SqlExpressionParser.Expression whereExpression,
            List<String> parameters
    ) throws Exception {

        if (database == null) {
            throw new IllegalArgumentException(
                    "Database cannot be null."
            );
        }

        if (tableName == null || tableName.isBlank()) {
            throw new IllegalArgumentException(
                    "Table name cannot be blank."
            );
        }

        if (constraints == null) {
            throw new IllegalArgumentException(
                    "Table constraints cannot be null."
            );
        }

        if (whereExpression == null) {
            throw new IllegalArgumentException(
                    "WHERE expression cannot be null."
            );
        }

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Query parameters cannot be null."
            );
        }

        SelectUniqueIndexCatalog catalog =
                new SelectUniqueIndexCatalog(
                        constraints
                );

        List<IndexLookupPlan> lookupPlans =
                lookupPlanner.plan(
                        catalog,
                        whereExpression,
                        parameters
                );

        if (lookupPlans.isEmpty()) {
            return null;
        }

        return recordReader.snapshotTableRecordsByIndex(
                database,
                tableName,
                lookupPlans
        );
    }
}