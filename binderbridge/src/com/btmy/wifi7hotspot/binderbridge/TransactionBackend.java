package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.util.Arrays;
import java.util.UUID;

/**
 * Single-attempt saved auto-shutdown transaction engine; recorded intent is never treated as proof of ownership.
 * 中文：单次尝试的已保存自动关闭配置事务引擎，遵循无 CAS 红线，不以意图阶段冒充写入归属。
 */
public final class TransactionBackend implements TransactionBridge.Backend {
    /**
     * Exclusive lease store backing the root-private transaction journal file.
     * 中文：管理 Root 私有事务日志独占租约的存储接口。
     */
    public interface Store {
        /**
         * Acquires the shared exclusive lease; returns {@code null} when absent on non-create calls.
         * 中文：获取共享独占租约；非创建调用遇到存储缺失时返回 {@code null}。
         */
        Lease acquire(boolean create) throws Exception;
    }
    /**
     * Active exclusive lease over the transaction journal; must be closed to release the shared lock.
     * 中文：事务日志文件的有效独占租约，关闭时释放底层共享文件锁。
     */
    public interface Lease extends AutoCloseable {
        /** Reads the current journal bytes, or {@code null} if no transaction exists. 中文：读取当前事务日志字节。 */
        byte[] read() throws Exception;
        /** Atomically publishes the initial {@code PREPARED} journal. 中文：原子发布初始 {@code PREPARED} 日志。 */
        void publish(byte[] record) throws Exception;
        /** Atomically replaces the journal after verifying {@code expected}. 中文：核对旧字节后原子替换日志。 */
        void replace(byte[] expected, byte[] next) throws Exception;
        /** Deletes the journal after verifying it still matches {@code expected}. 中文：核对一致后删除事务日志。 */
        void discard(byte[] expected) throws Exception;
        /** Releases the underlying exclusive file lock. 中文：释放底层独占文件锁。 */
        @Override void close() throws IOException;
    }
    /**
     * Validated pair of a serialized {@code SoftApConfiguration} parcel and its auto-shutdown enabled flag.
     * 中文：已校验的 {@code SoftApConfiguration} 完整 Parcel 字节与自动关闭开关状态快照。
     */
    public static final class Snapshot {
        private final byte[] parcel;
        final boolean enabled;
        /**
         * Creates an immutable configuration snapshot after verifying parcel size bounds.
         * 中文：校验 Parcel 字节长度在允许范围内后构造不可变配置快照。
         */
        public Snapshot(byte[] parcel, boolean enabled) throws TransactionBridge.Failure {
            if (parcel == null || parcel.length < 1 || parcel.length > CheckpointRecord.MAX_PARCEL_BYTES)
                throw new TransactionBridge.Failure(TransactionBridge.Status.UNAVAILABLE);
            this.parcel = parcel.clone(); this.enabled = enabled;
        }
        /** Returns a defensive copy of the marshalled configuration parcel. 中文：返回配置 Parcel 的防御性拷贝。 */
        public byte[] parcel() { return parcel.clone(); }
        /** Returns the observed auto-shutdown enabled state. 中文：返回观测到的自动关闭启用状态。 */
        public boolean enabled() { return enabled; }
    }
    /**
     * Configuration transport encapsulating full-Parcel reads, reversible candidate synthesis, and writes.
     * 中文：封装完整 Parcel 读取、可逆候选配置构建、离线校验与配置写入的传输接口。
     */
    public interface Configuration {
        /** Reads the live saved configuration snapshot from the Wi-Fi service. 中文：读取系统当前已保存配置快照。 */
        Snapshot read() throws Exception;
        /** Builds and roundtrip-verifies the candidate snapshot. 中文：生成并往返校验候选配置快照。 */
        Snapshot prepare(Snapshot original, TransactionBridge.AutoShutdown target) throws Exception;
        /** Validates a saved snapshot against Parcelable rules. 中文：本地校验已保存快照合法性。 */
        void validate(Snapshot saved) throws Exception;
        /** Resolves mutating handles and decodes the target parcel. 中文：写入前预解析句柄并解码。 */
        Object prepareWrite(byte[] parcel) throws Exception;
        /** Dispatches a single prepared write without retries. 中文：派发单次配置写入且不重试。 */
        Object write(Object prepared) throws Exception;
    }
    private final Store store;
    private final Configuration configuration;
    private final String build;
    private final String boot;
    /**
     * Constructs a transaction backend bound to the current OS build fingerprint and kernel boot UUID.
     * 中文：构造绑定当前系统构建指纹与内核启动 UUID 的配置事务后端实例。
     */
    public TransactionBackend(Store store, Configuration configuration, String build, String boot) throws TransactionBridge.Failure {
        if (store == null || configuration == null || !CheckpointRecord.validBuild(build) || !CheckpointRecord.validBoot(boot))
            throw new TransactionBridge.Failure(TransactionBridge.Status.UNAVAILABLE);
        this.store = store; this.configuration = configuration; this.build = build; this.boot = boot;
    }

    /**
     * Executes one transaction lifecycle operation ({@code prepare}, {@code status}, {@code apply},
     * {@code restore}, or {@code discard}) under the exclusive journal lease.
     * 中文：在独占日志租约下执行单次事务操作（准备、查询、应用、恢复或丢弃）。
     */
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
