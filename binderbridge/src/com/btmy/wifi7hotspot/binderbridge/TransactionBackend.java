package com.btmy.wifi7hotspot.binderbridge;

import java.util.Arrays;
import java.util.UUID;

/** Single-attempt saved idle-switch transactions; intent is never treated as proof of ownership. */
public final class TransactionBackend implements TransactionBridge.Backend {
    public interface Store { Lease acquire(boolean create) throws Exception; }
    public interface Lease extends AutoCloseable {
        byte[] read() throws Exception;
        void publish(byte[] record) throws Exception;
        void replace(byte[] expected, byte[] next) throws Exception;
        void discard(byte[] expected) throws Exception;
        @Override void close() throws Exception;
    }
    public static final class Snapshot {
        private final byte[] parcel;
        final boolean enabled;
        public Snapshot(byte[] parcel, boolean enabled) throws TransactionBridge.Failure {
            if (parcel == null || parcel.length < 1 || parcel.length > CheckpointRecord.MAX_PARCEL_BYTES)
                throw new TransactionBridge.Failure(TransactionBridge.Status.UNAVAILABLE);
            this.parcel = parcel.clone(); this.enabled = enabled;
        }
        public byte[] parcel() { return parcel.clone(); }
        public boolean enabled() { return enabled; }
    }
    public interface Configuration {
        Snapshot read() throws Exception;
        Snapshot prepare(Snapshot original, TransactionBridge.AutoShutdown target) throws Exception;
        void validate(Snapshot saved) throws Exception;
        Object prepareWrite(byte[] parcel) throws Exception;
        Object write(Object prepared) throws Exception;
    }
    private final Store store;
    private final Configuration configuration;
    private final String build;
    private final String boot;
    public TransactionBackend(Store store, Configuration configuration, String build, String boot) throws TransactionBridge.Failure {
        if (store == null || configuration == null || !CheckpointRecord.validBuild(build) || !CheckpointRecord.validBoot(boot))
            throw new TransactionBridge.Failure(TransactionBridge.Status.UNAVAILABLE);
        this.store = store; this.configuration = configuration; this.build = build; this.boot = boot;
    }

    @Override public TransactionBridge.Result execute(TransactionBridge.Operation operation,
            TransactionBridge.AutoShutdown target, String expectedId) {
        Context context = new Context();
        try (Lease lease = store.acquire(operation == TransactionBridge.Operation.PREPARE)) {
            if (lease == null) return context.result(operation == TransactionBridge.Operation.STATUS
                    ? TransactionBridge.Status.ABSENT : TransactionBridge.Status.ID_MISMATCH);
            byte[] stored = lease.read();
            if (operation == TransactionBridge.Operation.PREPARE) return prepare(lease, stored, target, context);
            if (stored == null) return context.result(operation == TransactionBridge.Operation.STATUS
                    ? TransactionBridge.Status.ABSENT : TransactionBridge.Status.ID_MISMATCH);
            TransactionRecord record = TransactionRecord.decode(stored);
            if (expectedId != null && !expectedId.equals(record.id())) return context.result(TransactionBridge.Status.ID_MISMATCH);
            if (!record.compatible(build, boot)) return context.result(TransactionBridge.Status.INCOMPATIBLE_TRANSACTION);
            configuration.validate(new Snapshot(record.original(), record.idleBefore()));
            configuration.validate(new Snapshot(record.candidate(), record.idleCandidate()));
            context.record = record;
            context.relation = relation(record, configuration.read().parcel());
            switch (operation) {
                case STATUS: return context.result(TransactionBridge.Status.OBSERVED);
                case APPLY: return apply(lease, stored, context);
                case RESTORE: return restore(lease, stored, context);
                case DISCARD:
                    if (!isOriginal(context.relation)) return context.result(TransactionBridge.Status.CONFLICT);
                    lease.discard(stored);
                    return context.result(TransactionBridge.Status.DISCARDED);
                default: return context.result(TransactionBridge.Status.INVALID_REQUEST);
            }
        } catch (Throwable failure) {
            // After failed persistence, do not claim a phase or sampled relation survived atomically.
            return new TransactionBridge.Result(TransactionBridge.classify(failure), null,
                    TransactionBridge.Relation.UNKNOWN, context.attempted);
        }
    }

    private TransactionBridge.Result prepare(Lease lease, byte[] stored, TransactionBridge.AutoShutdown target,
            Context context) throws Exception {
        if (stored != null) {
            TransactionRecord.decode(stored);
            return context.result(TransactionBridge.Status.ALREADY_EXISTS);
        }
        Snapshot original = configuration.read();
        Snapshot candidate = configuration.prepare(original, target);
        TransactionRecord record = new TransactionRecord(build, boot, UUID.randomUUID().toString(),
                TransactionBridge.Phase.PREPARED, 1, original.enabled, candidate.enabled, original.parcel(), candidate.parcel());
        if (!Arrays.equals(original.parcel(), configuration.read().parcel())) return context.result(TransactionBridge.Status.CONFLICT);
        lease.publish(record.encode());
        context.record = record;
        context.relation = relation(record, original.parcel());
        return context.result(TransactionBridge.Status.PREPARED);
    }

    private TransactionBridge.Result apply(Lease lease, byte[] stored, Context context) throws Exception {
        if (context.record.phase() != TransactionBridge.Phase.PREPARED) return context.result(TransactionBridge.Status.INVALID_PHASE);
        if (!isOriginal(context.relation)) return context.result(TransactionBridge.Status.CONFLICT);
        if (context.relation == TransactionBridge.Relation.BOTH) {
            persist(lease, stored, context, TransactionBridge.Phase.UNCHANGED);
            return context.result(TransactionBridge.Status.NO_CHANGE);
        }
        Object prepared = configuration.prepareWrite(context.record.candidate());
        persist(lease, stored, context, TransactionBridge.Phase.APPLY_INTENT);
        context.relation = relation(context.record, configuration.read().parcel());
        if (context.relation != TransactionBridge.Relation.ORIGINAL) return context.result(TransactionBridge.Status.CONFLICT);
        return dispatch(lease, context, prepared, true);
    }

    private TransactionBridge.Result restore(Lease lease, byte[] stored, Context context) throws Exception {
        TransactionBridge.Phase phase = context.record.phase();
        if (phase == TransactionBridge.Phase.PREPARED) return context.result(TransactionBridge.Status.INVALID_PHASE);
        if (isOriginal(context.relation)) {
            if (phase == TransactionBridge.Phase.UNCHANGED) return context.result(TransactionBridge.Status.NO_CHANGE);
            if (phase != TransactionBridge.Phase.RESTORED) persist(lease, stored, context, TransactionBridge.Phase.RESTORED);
            return context.result(TransactionBridge.Status.ALREADY_ORIGINAL);
        }
        if (context.relation == TransactionBridge.Relation.OTHER) return context.result(TransactionBridge.Status.CONFLICT);
        if (phase != TransactionBridge.Phase.APPLIED) return context.result(TransactionBridge.Status.UNCONFIRMED);
        Object prepared = configuration.prepareWrite(context.record.original());
        persist(lease, stored, context, TransactionBridge.Phase.RESTORE_INTENT);
        context.relation = relation(context.record, configuration.read().parcel());
        if (context.relation != TransactionBridge.Relation.CANDIDATE) return context.result(TransactionBridge.Status.CONFLICT);
        return dispatch(lease, context, prepared, false);
    }

    private TransactionBridge.Result dispatch(Lease lease, Context context, Object prepared, boolean apply) throws Exception {
        Object accepted;
        context.attempted = true;
        context.relation = TransactionBridge.Relation.UNKNOWN;
        try {
            accepted = configuration.write(prepared);
        } catch (Throwable failure) {
            observeAfterDispatch(context);
            return context.result(TransactionBridge.Status.UNCONFIRMED);
        }
        observeAfterDispatch(context);
        TransactionBridge.Relation expected = apply ? TransactionBridge.Relation.CANDIDATE : TransactionBridge.Relation.ORIGINAL;
        if (Boolean.TRUE.equals(accepted) && context.relation == expected) {
            persist(lease, context.record.encode(), context,
                    apply ? TransactionBridge.Phase.APPLIED : TransactionBridge.Phase.RESTORED);
            return context.result(apply ? TransactionBridge.Status.APPLIED : TransactionBridge.Status.RESTORED);
        }
        TransactionBridge.Relation unchanged = apply ? TransactionBridge.Relation.ORIGINAL : TransactionBridge.Relation.CANDIDATE;
        if (Boolean.FALSE.equals(accepted) && context.relation == unchanged) return context.result(TransactionBridge.Status.WRITE_REJECTED);
        return context.result(TransactionBridge.Status.UNCONFIRMED);
    }
    private void observeAfterDispatch(Context context) {
        try { context.relation = relation(context.record, configuration.read().parcel()); }
        catch (Throwable failure) { context.relation = TransactionBridge.Relation.UNKNOWN; }
    }
    private static void persist(Lease lease, byte[] stored, Context context, TransactionBridge.Phase phase) throws Exception {
        TransactionRecord next = context.record.withPhase(phase);
        lease.replace(stored, next.encode());
        context.record = next;
    }
    private static boolean isOriginal(TransactionBridge.Relation relation) {
        return relation == TransactionBridge.Relation.ORIGINAL || relation == TransactionBridge.Relation.BOTH;
    }
    private static TransactionBridge.Relation relation(TransactionRecord record, byte[] current) {
        boolean original = Arrays.equals(record.original(), current), candidate = Arrays.equals(record.candidate(), current);
        if (original && candidate) return TransactionBridge.Relation.BOTH;
        if (original) return TransactionBridge.Relation.ORIGINAL;
        return candidate ? TransactionBridge.Relation.CANDIDATE : TransactionBridge.Relation.OTHER;
    }
    private static final class Context {
        TransactionRecord record;
        TransactionBridge.Relation relation = TransactionBridge.Relation.UNKNOWN;
        boolean attempted;
        TransactionBridge.Result result(TransactionBridge.Status status) {
            return new TransactionBridge.Result(status, record, relation, attempted);
        }
    }
}
