package com.btmy.wifi7hotspot;

/** Explicit operation and correlation ID; strings are validated before shell construction. */
public final class TransactionRequest {
    public final String operation, policy, id;
    public TransactionRequest(String operation, String policy, String id) {
        this.operation = choice(operation, "prepare", "status", "apply", "restore", "discard");
        boolean identified = !"prepare".equals(operation) && !"status".equals(operation);
        if (identified ? !validId(id) : id != null) throw invalid();
        if ("prepare".equals(operation)) this.policy = choice(policy == null ? "keep" : policy, "keep", "enabled", "disabled");
        else { if (policy != null) throw invalid(); this.policy = null; }
        this.id = id;
    }
    public String command() {
        return "config-transaction " + operation + (policy == null ? "" : " --auto-shutdown " + policy)
                + (id == null ? "" : " --transaction-id " + id) + " --json";
    }
    public static boolean validId(String id) {
        return id != null && id.matches("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");
    }
    static String choice(Object value, String... options) {
        for (String option : options) if (option.equals(value)) return option;
        throw invalid();
    }
    private static IllegalArgumentException invalid() { return new IllegalArgumentException("Invalid transaction request"); }
}
