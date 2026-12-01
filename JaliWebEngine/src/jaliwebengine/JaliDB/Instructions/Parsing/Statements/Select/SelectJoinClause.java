package jaliwebengine.JaliDB.Instructions.Parsing.Statements.Select;

public final class SelectJoinClause {

    public enum JoinType {
        INNER,
        LEFT,
        RIGHT,
        FULL
    }

    private final JoinType joinType;
    private final SelectTableReference tableReference;
    private final String onExpression;

    public SelectJoinClause(
            JoinType joinType,
            SelectTableReference tableReference,
            String onExpression
    ) {

        if (joinType == null) {
            throw new IllegalArgumentException(
                    "JOIN type cannot be null."
            );
        }

        if (tableReference == null) {
            throw new IllegalArgumentException(
                    "JOIN table reference cannot be null."
            );
        }

        if (onExpression == null || onExpression.isBlank()) {
            throw new IllegalArgumentException(
                    "JOIN requires an ON expression."
            );
        }

        this.joinType = joinType;
        this.tableReference = tableReference;
        this.onExpression = onExpression.strip();
    }

    public JoinType getJoinType() {
        return joinType;
    }

    public SelectTableReference getTableReference() {
        return tableReference;
    }

    public String getOnExpression() {
        return onExpression;
    }

    @Override
    public String toString() {
        return joinType
                + " JOIN "
                + tableReference
                + " ON "
                + onExpression;
    }
}