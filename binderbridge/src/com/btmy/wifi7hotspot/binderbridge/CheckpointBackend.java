package com.btmy.wifi7hotspot.binderbridge;

import java.util.Arrays;

/** Device-local checkpoint operations; deliberately has no configuration setter or AP control API. */
public final class CheckpointBackend implements CheckpointBridge.Backend {
    public interface Configuration {
        /** Read complete configuration and validate a strict Parcelable roundtrip. */
        byte[] read() throws Exception;
        /** Validate saved bytes without looking up or reading the framework service. */
        void validate(byte[] parcel) throws Exception;
    }
    public interface Store {
        /** Missing storage returns null for an operation other than create. */
        Lease acquire(boolean create) throws Exception;
    }
    public interface Lease extends AutoCloseable {
        byte[] read() throws Exception;
        void publish(byte[] record) throws Exception;
        void discard() throws Exception;
        @Override void close() throws Exception;
    }

    private final Store store;
    private final Configuration configuration;
    private final String build;
    private final String boot;

    public CheckpointBackend(Store store, Configuration configuration, String build, String boot)
            throws CheckpointBridge.Failure {
        if (store == null || configuration == null || !CheckpointRecord.validBuild(build)
                || !CheckpointRecord.validBoot(boot)) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
        this.store = store;
        this.configuration = configuration;
        this.build = build;
        this.boot = boot;
    }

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
