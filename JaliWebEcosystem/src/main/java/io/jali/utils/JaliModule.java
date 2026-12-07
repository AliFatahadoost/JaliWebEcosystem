package io.jali.utils;

import java.util.Objects;

/**
 * Base class for every user-authored Jali Java module.
 *
 * <p>Every module receives a request-scoped instance. The inherited,
 * request-scoped {@code REQUEST_TOKEN} field is intentionally final so a
 * module cannot accidentally share one caller's token with another request.
 * Do not make this field static.</p>
 */
public abstract class JaliModule {

    protected final String REQUEST_TOKEN;
    protected final JaliContext JALI_CONTEXT;

    protected JaliModule(JaliContext context) {
        this.JALI_CONTEXT = Objects.requireNonNull(context, "JaliContext is required.");
        this.REQUEST_TOKEN = context.requestToken();
    }

    /** Entry point invoked by the Jali runtime. */
    public abstract Object execute(JaliContext context) throws Exception;
}
