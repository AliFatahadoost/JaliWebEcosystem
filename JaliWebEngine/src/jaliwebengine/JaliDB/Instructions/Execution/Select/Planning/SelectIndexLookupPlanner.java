package jaliwebengine.JaliDB.Instructions.Execution.Select.Planning;

import jaliwebengine.JaliDB.Instructions.SqlExpressionParser;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexCandidatePlanner.IndexLookupCandidate;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectUniqueIndexCatalog.IndexDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Builds executable index lookup plans from a parsed WHERE expression.
 *
 * This class does not execute index searches. It combines:
 *
 * - Predicate extraction and candidate selection.
 * - Safe lookup-key resolution.
 *
 * The resulting plans can later be executed against TableManager
 * while holding the table runtime lock.
 */
public final class SelectIndexLookupPlanner {

    private final SelectIndexCandidatePlanner candidatePlanner;
    private final SelectIndexLookupKeyResolver keyResolver;

    public SelectIndexLookupPlanner() {

        this.candidatePlanner =
                new SelectIndexCandidatePlanner();

        this.keyResolver =
                new SelectIndexLookupKeyResolver();
    }

    /**
     * Builds index lookup plans for the supplied WHERE expression.
     *
     * Only predicates that match a known single-column unique
     * index and have safely resolvable exact lookup keys are
     * included.
     *
     * An empty result means the query should use its normal
     * record-reading path.
     */
    public List<IndexLookupPlan> plan(
            SelectUniqueIndexCatalog catalog,
            SqlExpressionParser.Expression expression,
            List<String> parameters
    ) {

        if (catalog == null) {
            throw new IllegalArgumentException(
                    "Unique index catalog cannot be null."
            );
        }

        if (expression == null) {
            return Collections.emptyList();
        }

        if (parameters == null) {
            throw new IllegalArgumentException(
                    "Query parameters cannot be null."
            );
        }

        List<IndexLookupCandidate> candidates =
                candidatePlanner.plan(
                        catalog,
                        expression
                );

        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }

        List<IndexLookupPlan> plans =
                new ArrayList<>(candidates.size());

        for (IndexLookupCandidate candidate : candidates) {

            if (candidate == null) {
                continue;
            }

            List<String> lookupKeys =
                    keyResolver.resolve(
                            candidate.getPredicate(),
                            parameters
                    );

            /*
             * No safe exact lookup key means this predicate
             * cannot be used to narrow the record search.
             */
            if (lookupKeys.isEmpty()) {
                continue;
            }

            plans.add(
                    new IndexLookupPlan(
                            candidate.getIndexDefinition(),
                            candidate.getColumnName(),
                            lookupKeys
                    )
            );
        }

        if (plans.isEmpty()) {
            return Collections.emptyList();
        }

        return Collections.unmodifiableList(plans);
    }

    /**
     * Immutable description of one index lookup.
     */
    public static final class IndexLookupPlan {

        private final IndexDefinition indexDefinition;
        private final String columnName;
        private final List<String> lookupKeys;

        private IndexLookupPlan(
                IndexDefinition indexDefinition,
                String columnName,
                List<String> lookupKeys
        ) {

            if (indexDefinition == null) {
                throw new IllegalArgumentException(
                        "Index definition cannot be null."
                );
            }

            if (columnName == null || columnName.isBlank()) {
                throw new IllegalArgumentException(
                        "Column name cannot be blank."
                );
            }

            if (lookupKeys == null || lookupKeys.isEmpty()) {
                throw new IllegalArgumentException(
                        "At least one lookup key is required."
                );
            }

            this.indexDefinition = indexDefinition;
            this.columnName = columnName;

            this.lookupKeys = Collections.unmodifiableList(
                    new ArrayList<>(lookupKeys)
            );
        }

        public IndexDefinition getIndexDefinition() {
            return indexDefinition;
        }

        public String getIndexName() {
            return indexDefinition.getIndexName();
        }

        public String getColumnName() {
            return columnName;
        }

        public List<String> getLookupKeys() {
            return lookupKeys;
        }
    }
}