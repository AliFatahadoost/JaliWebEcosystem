package jaliwebengine.JaliDB.Instructions.Execution.Select.Planning;

import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectIndexPredicateExtractor.EqualityPredicate;
import jaliwebengine.JaliDB.Instructions.Execution.Select.Planning.SelectUniqueIndexCatalog.IndexDefinition;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/**
 * Matches extracted equality predicates against available
 * single-column UNIQUE and PRIMARY KEY indexes.
 *
 * This class only creates lookup candidates.
 * It does not execute index searches or retrieve records.
 */
public final class SelectIndexCandidatePlanner {

    private final SelectIndexPredicateExtractor predicateExtractor;

    public SelectIndexCandidatePlanner() {

        this.predicateExtractor =
                new SelectIndexPredicateExtractor();
    }

    /**
     * Finds predicates that can use a single-column index.
     *
     * Composite indexes are deliberately excluded here.
     * They will be handled by a separate planning step.
     */
    public List<IndexLookupCandidate> plan(
            SelectUniqueIndexCatalog catalog,
            jaliwebengine.JaliDB.Instructions.SqlExpressionParser.Expression expression
    ) {

        if (catalog == null) {
            throw new IllegalArgumentException(
                    "Index catalog cannot be null."
            );
        }

        if (expression == null) {
            return Collections.emptyList();
        }

        List<EqualityPredicate> predicates =
                predicateExtractor.extract(expression);

        if (predicates.isEmpty()) {
            return Collections.emptyList();
        }

        List<IndexLookupCandidate> candidates =
                new ArrayList<>(predicates.size());

        for (EqualityPredicate predicate : predicates) {

            String columnName =
                    normalizeColumnName(predicate.getColumnName());

            /*
             * Qualified references such as table.column are
             * skipped for now. The planner must not guess which
             * table owns a qualified column.
             */
            if (columnName == null
                    || columnName.indexOf('.') >= 0) {
                continue;
            }

            IndexDefinition indexDefinition =
                    catalog.findSingleColumnIndex(columnName);

            if (indexDefinition == null) {
                continue;
            }

            candidates.add(
                    new IndexLookupCandidate(
                            indexDefinition,
                            predicate
                    )
            );
        }

        return Collections.unmodifiableList(candidates);
    }

    private String normalizeColumnName(
            String columnName
    ) {

        if (columnName == null || columnName.isBlank()) {
            return null;
        }

        return columnName
                .trim()
                .toLowerCase(Locale.ROOT);
    }

    /**
     * Represents a possible exact-key index lookup.
     *
     * The value operand remains unresolved so that parameter
     * handling and index-key compatibility can be validated
     * by the next planning component.
     */
    public static final class IndexLookupCandidate {

        private final IndexDefinition indexDefinition;
        private final EqualityPredicate predicate;

        private IndexLookupCandidate(
                IndexDefinition indexDefinition,
                EqualityPredicate predicate
        ) {

            if (indexDefinition == null || predicate == null) {
                throw new IllegalArgumentException(
                        "Index definition and predicate are required."
                );
            }

            this.indexDefinition = indexDefinition;
            this.predicate = predicate;
        }

        public IndexDefinition getIndexDefinition() {
            return indexDefinition;
        }

        public EqualityPredicate getPredicate() {
            return predicate;
        }

        public String getIndexName() {
            return indexDefinition.getIndexName();
        }

        public String getColumnName() {
            return predicate.getColumnName();
        }

        public boolean isParameterized() {
            return predicate.isParameterized();
        }
    }
}