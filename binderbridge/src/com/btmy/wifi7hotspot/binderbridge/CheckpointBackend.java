package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.util.Arrays;

/**
 * Device-local checkpoint operations; deliberately exposes no configuration setter or AP control API.
 * 中文：设备本地检查点操作后端，仅负责保存与校验配置快照，刻意不提供写配置或热点开关能力。
 */
public final class CheckpointBackend implements CheckpointBridge.Backend {
    /**
     * Read-only framework configuration adapter for capturing and validating Parcelable snapshots.
     * 中文：只读系统热点配置适配器，用于抓取完整配置并校验已保存的 Parcel 字节。
     */
    public interface Configuration {
        /**
         * Reads complete framework configuration and validates a strict Parcelable roundtrip.
         * 中文：读取完整系统热点配置并执行严格的 Parcelable 往返一致性校验。
         */
        byte[] read() throws Exception;
        /**
         * Validates saved parcel bytes without looking up or reading the framework service.
         * 中文：在本地校验已保存的 Parcel 字节，不访问系统框架服务。
         */
        void validate(byte[] parcel) throws Exception;
    }
    /**
     * Exclusive lease store backing the root-private checkpoint file.
     * 中文：管理 Root 私有检查点文件独占租约的存储抽象。
     */
    public interface Store {
        /**
         * Acquires the exclusive lease; missing storage returns {@code null} for non-create calls.
         * 中文：获取独占租约；非创建操作遇到目录缺失时返回 {@code null}。
         */
        Lease acquire(boolean create) throws Exception;
    }
    /**
     * Active exclusive lease over checkpoint storage; closing releases the file lock.
     * 中文：检查点存储的有效独占租约，关闭时释放底层文件锁。
     */
    public interface Lease extends AutoCloseable {
        /**
         * Reads the stored checkpoint bytes, or {@code null} if absent.
         * 中文：读取已保存检查点字节，不存在则返回 {@code null}。
         */
        byte[] read() throws Exception;
        /** Atomically publishes a new checkpoint record. 中文：原子发布新的检查点记录。 */
        void publish(byte[] record) throws Exception;
        /** Discards the currently observed checkpoint record. 中文：删除当前已观测的检查点记录。 */
        void discard() throws Exception;
        /** Releases the exclusive lock and underlying file handle. 中文：释放独占锁与底层文件句柄。 */
        @Override void close() throws IOException;
    }

    private final Store store;
    private final Configuration configuration;
    private final String build;
    private final String boot;

    /**
     * Creates a checkpoint backend bound to the current OS build fingerprint and kernel boot ID.
     * 中文：构造绑定当前系统构建指纹与内核启动 ID 的检查点后端实例。
     */
    public CheckpointBackend(Store store, Configuration configuration, String build, String boot)
            throws CheckpointBridge.Failure {
        if (store == null || configuration == null || !CheckpointRecord.validBuild(build)
                || !CheckpointRecord.validBoot(boot)) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
        this.store = store;
        this.configuration = configuration;
        this.build = build;
        this.boot = boot;
    }

    /**
     * Executes one checkpoint lifecycle operation under the exclusive storage lease.
     * 中文：在独占存储租约保护下执行单次检查点生命周期操作。
     */
    @Override public CheckpointBridge.Result execute(CheckpointBridge.Operation operation) throws Exception {
        try (Lease lease = store.acquire(operation == CheckpointBridge.Operation.CREATE)) {
            if (lease == null) return new CheckpointBridge.Result(CheckpointBridge.Status.ABSENT);
            byte[] saved = lease.read();
            if (operation == CheckpointBridge.Operation.CREATE) {
                if (saved != null) {
                    CheckpointRecord.decode(saved); // Foreign/corrupt files are never treated as our checkpoint.
                    return new CheckpointBridge.Result(CheckpointBridge.Status.ALREADY_EXISTS);
                }
                byte[] first = configuration.read();
                CheckpointRecord record = new CheckpointRecord(build, boot, first);
                // A racing saved-setting change must not silently become a supposedly current checkpoint.
                if (!Arrays.equals(first, configuration.read())) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
                lease.publish(record.encode());
                return new CheckpointBridge.Result(CheckpointBridge.Status.CREATED, true, record.parcelBytes());
            }
            if (saved == null) return new CheckpointBridge.Result(CheckpointBridge.Status.ABSENT);
            CheckpointRecord record = CheckpointRecord.decode(saved);
            if (operation == CheckpointBridge.Operation.DISCARD) {
                // Structural validation, not same-build decoding: stale owned checkpoints can be removed.
                lease.discard();
                return new CheckpointBridge.Result(CheckpointBridge.Status.DISCARDED);
            }
            if (!record.compatible(build, boot)) throw new CheckpointBridge.Failure(CheckpointBridge.Status.INCOMPATIBLE_CHECKPOINT);
            configuration.validate(record.parcel());
            if (operation == CheckpointBridge.Operation.STATUS) {
                return new CheckpointBridge.Result(CheckpointBridge.Status.PRESENT, null, record.parcelBytes());
            }
            return new CheckpointBridge.Result(CheckpointBridge.Status.CHECKED,
                    Arrays.equals(record.parcel(), configuration.read()), record.parcelBytes());
        }
    }
}
