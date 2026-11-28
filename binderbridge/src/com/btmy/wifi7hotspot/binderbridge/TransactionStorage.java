package com.btmy.wifi7hotspot.binderbridge;

import java.util.Arrays;
import java.util.UUID;

/**
 * Root-private transaction journal storage; every operation holds the shared checkpoint lock.
 * 中文：Root 私有事务日志存储策略，所有读写与替换操作均受共享检查点独占锁保护。
 */
public final class TransactionStorage implements TransactionBackend.Store {
    static final String JOURNAL = CheckpointStorage.DIRECTORY + "/transaction-v1.bin";
    private static final String PENDING_PREFIX = "transaction-v1-";
    private static final String PENDING_PATTERN = PENDING_PREFIX
            + "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.pending";

    /**
     * Extended private filesystem interface adding same-directory atomic replace for journal updates.
     * 中文：扩展自 {@link CheckpointStorage.FileSystem}，增加同目录原子替换能力以更新事务日志。
     */
    public interface FileSystem extends CheckpointStorage.FileSystem {
        /**
         * Atomically renames {@code from} over {@code to} within the private directory under the shared lock.
         * 中文：在持有共享锁时于私有目录内将 {@code from} 原子重命名覆盖 {@code to}。
         */
        void atomicReplace(String from, String to) throws Exception;
    }

    private final FileSystem files;

    /**
     * Creates a transaction journal storage controller backed by the given filesystem adapter.
     * 中文：使用给定文件系统适配器构造事务日志存储控制器。
     */
    public TransactionStorage(FileSystem files) {
        if (files == null) throw new IllegalArgumentException("Missing transaction storage");
        this.files = files;
    }

    /**
     * Acquires the shared checkpoint directory lock and opens a validated journal lease.
     * 中文：获取共享检查点目录独占锁并返回经目录与锁节点核验的事务日志租约。
     */
    @Override public TransactionBackend.Lease acquire(boolean create) throws Exception {
        return translate(() -> {
            // Acquire only: the standalone checkpoint's read/publish/discard are never invoked.
            CheckpointBackend.Lease lock = new CheckpointStorage(files).acquire(create);
            if (lock == null) return null;
            try {
                return new JournalLease(lock);
            } catch (Exception failure) {
                lock.close();
                throw failure;
            }
        });
    }

    private final class JournalLease implements TransactionBackend.Lease {
        private final CheckpointBackend.Lease sharedLock;
        private final CheckpointStorage.Metadata directory;
        private final CheckpointStorage.Metadata lockFile;
        private CheckpointStorage.Metadata observed;
        private byte[] observedBytes;
        private boolean closed;

        JournalLease(CheckpointBackend.Lease sharedLock) throws Exception {
            this.sharedLock = sharedLock;
            directory = files.metadata(CheckpointStorage.DIRECTORY);
            lockFile = files.metadata(CheckpointStorage.LOCK);
            checkLease();
        }

        @Override public byte[] read() throws Exception {
            return translate(() -> {
                checkLease();
                CheckpointStorage.Metadata path = files.metadata(JOURNAL);
                if (path == null) {
                    observed = null;
                    observedBytes = null;
                    return null;
                }
                if (path.links == 2) {
                    finishPublication(path);
                    path = files.metadata(JOURNAL);
                }
                byte[] bytes = readFile(JOURNAL, path, 1);
                TransactionRecord.decode(bytes);
                observed = path;
                observedBytes = bytes.clone();
                return bytes;
            });
        }

        @Override public void publish(byte[] bytes) throws Exception {
            translate(() -> {
                checkLease();
                TransactionRecord record = decode(bytes);
                if (record.phase() != TransactionBridge.Phase.PREPARED || record.revision() != 1) {
                    throw invalid();
                }
                if (files.metadata(JOURNAL) != null) throw failure(TransactionBridge.Status.ALREADY_EXISTS);
                Temporary temporary = writeTemporary(bytes);
                try {
                    checkLease();
                    temporary.verify();
                    try {
                        files.linkNew(temporary.path, JOURNAL);
                    } catch (CheckpointStorage.Exists conflict) {
                        throw failure(TransactionBridge.Status.ALREADY_EXISTS);
                    }
                    files.unlink(temporary.path);
                    temporary.owned = false;
                    finishWrite(temporary.metadata, bytes);
                } finally {
                    temporary.close();
                }
                return null;
            });
        }

        @Override public void replace(byte[] expected, byte[] next) throws Exception {
            translate(() -> {
                checkLease();
                TransactionRecord previous = decode(expected);
                TransactionRecord replacement = decode(next);
                if (!previous.id().equals(replacement.id()) || previous.revision() == Long.MAX_VALUE
                        || replacement.revision() != previous.revision() + 1
                        || !Arrays.equals(previous.withPhase(replacement.phase()).encode(), next)) {
                    throw invalid();
                }
                requireExpected(expected);
                Temporary temporary = writeTemporary(next);
                try {
                    // The complete expected bytes and original inode are checked again after I/O.
                    // Shared locking excludes cooperating writers. rename is atomic, not an OS CAS
                    // against an unrelated root process that ignores this lock.
                    requireExpected(expected);
                    temporary.verify();
                    files.atomicReplace(temporary.path, JOURNAL);
                    temporary.owned = false;
                    finishWrite(temporary.metadata, next);
                } finally {
                    temporary.close();
                }
                return null;
            });
        }

        @Override public void discard(byte[] expected) throws Exception {
            translate(() -> {
                requireExpected(expected);
                files.unlink(JOURNAL);
                files.syncDirectory(CheckpointStorage.DIRECTORY);
                observed = null;
                observedBytes = null;
                return null;
            });
        }

        private void requireExpected(byte[] expected) throws Exception {
            checkLease();
            decode(expected);
            if (observed == null || observedBytes == null || !Arrays.equals(observedBytes, expected)) {
                throw failure(TransactionBridge.Status.CONFLICT);
            }
            CheckpointStorage.Metadata current = files.metadata(JOURNAL);
            if (!observed.sameFile(current)) throw failure(TransactionBridge.Status.CONFLICT);
            byte[] bytes = readFile(JOURNAL, current, 1);
            TransactionRecord currentRecord = TransactionRecord.decode(bytes);
            TransactionRecord expectedRecord = TransactionRecord.decode(expected);
            if (!Arrays.equals(expected, bytes) || !currentRecord.id().equals(expectedRecord.id())
                    || currentRecord.revision() != expectedRecord.revision()) {
                throw failure(TransactionBridge.Status.CONFLICT);
            }
            checkLease();
            if (!current.sameFile(files.metadata(JOURNAL))) throw failure(TransactionBridge.Status.CONFLICT);
        }

        private Temporary writeTemporary(byte[] bytes) throws Exception {
            String path = CheckpointStorage.DIRECTORY + "/" + PENDING_PREFIX + UUID.randomUUID() + ".pending";
            Temporary temporary = new Temporary(path);
            try {
                try (CheckpointStorage.Handle handle = files.open(path, CheckpointStorage.OpenMode.EXCLUSIVE)) {
                    temporary.owned = true;
                    temporary.metadata = handle.metadata();
                    privateFile(temporary.metadata, 1);
                    handle.writeAll(bytes);
                    handle.sync();
                    temporary.metadata = handle.metadata();
                    privateFile(temporary.metadata, 1);
                    if (temporary.metadata.size != bytes.length) throw invalid();
                    temporary.verify();
                }
                // The exact future record is verified before any existing journal can be replaced.
                if (!Arrays.equals(bytes, readFile(path, temporary.metadata, 1))) throw invalid();
                return temporary;
            } catch (Exception failure) {
                temporary.close();
                throw failure;
            }
        }

        private void finishWrite(CheckpointStorage.Metadata expected, byte[] bytes) throws Exception {
            checkLease();
            CheckpointStorage.Metadata current = files.metadata(JOURNAL);
            privateFile(current, 1);
            if (!expected.sameFile(current) || !Arrays.equals(bytes, readFile(JOURNAL, current, 1))) throw unsafe();
            files.syncDirectory(CheckpointStorage.DIRECTORY);
            observed = current;
            observedBytes = bytes.clone();
        }

        private void finishPublication(CheckpointStorage.Metadata published) throws Exception {
            privateFile(published, 2);
            String pending = null;
            int entries = 0;
            for (String name : files.entryNames(CheckpointStorage.DIRECTORY)) {
                if (++entries > 128) throw unsafe();
                if (!name.matches(PENDING_PATTERN)) continue;
                String path = CheckpointStorage.DIRECTORY + "/" + name;
                CheckpointStorage.Metadata candidate = files.metadata(path);
                if (!published.sameFile(candidate)) continue;
                privateFile(candidate, 2);
                if (pending != null) throw unsafe();
                pending = path;
            }
            if (pending == null) throw unsafe();
            TransactionRecord record = TransactionRecord.decode(readFile(JOURNAL, published, 2));
            if (record.phase() != TransactionBridge.Phase.PREPARED || record.revision() != 1) throw invalid();
            checkLease();
            CheckpointStorage.Metadata candidate = files.metadata(pending);
            privateFile(candidate, 2);
            if (!published.sameFile(candidate) || !published.sameFile(files.metadata(JOURNAL))) throw unsafe();
            files.unlink(pending);
            files.syncDirectory(CheckpointStorage.DIRECTORY);
            CheckpointStorage.Metadata completed = files.metadata(JOURNAL);
            privateFile(completed, 1);
            if (!published.sameFile(completed)) throw unsafe();
        }

        private byte[] readFile(String path, CheckpointStorage.Metadata expected, int links) throws Exception {
            privateFile(expected, links);
            if (expected.size < 1 || expected.size > TransactionRecord.MAX_FILE_BYTES) throw invalid();
            try (CheckpointStorage.Handle handle = files.open(path, CheckpointStorage.OpenMode.READ)) {
                CheckpointStorage.Metadata opened = handle.metadata();
                privateFile(opened, links);
                if (!expected.sameFile(opened)) throw unsafe();
                byte[] bytes = handle.readBounded(TransactionRecord.MAX_FILE_BYTES);
                CheckpointStorage.Metadata after = handle.metadata();
                CheckpointStorage.Metadata named = files.metadata(path);
                privateFile(after, links);
                privateFile(named, links);
                if (bytes.length != expected.size || !opened.sameFile(after) || !opened.sameFile(named)) throw unsafe();
                return bytes;
            }
        }

        private void checkLease() throws Exception {
            if (closed) throw failure(TransactionBridge.Status.IO_ERROR);
            CheckpointStorage.Metadata currentDirectory = files.metadata(CheckpointStorage.DIRECTORY);
            if (directory == null || currentDirectory == null || !currentDirectory.directory
                    || currentDirectory.uid != 0 || (currentDirectory.mode & 07777) != 0700
                    || !sameInode(directory, currentDirectory)) throw unsafe();
            CheckpointStorage.Metadata currentLock = files.metadata(CheckpointStorage.LOCK);
            privateFile(currentLock, 1);
            if (lockFile == null || currentLock.size != 0 || !lockFile.sameFile(currentLock)) throw unsafe();
        }

        @Override public void close() throws Exception {
            if (closed) return;
            closed = true;
            translate(() -> { sharedLock.close(); return null; });
        }

        private final class Temporary implements AutoCloseable {
            final String path;
            CheckpointStorage.Metadata metadata;
            boolean owned;
            Temporary(String path) { this.path = path; }
            void verify() throws Exception {
                CheckpointStorage.Metadata current = files.metadata(path);
                privateFile(current, 1);
                if (metadata == null || !metadata.sameFile(current)) throw unsafe();
            }
            @Override public void close() throws Exception {
                if (!owned) return;
                CheckpointStorage.Metadata current = files.metadata(path);
                // Never delete a replaced file or an unknown temp entry during failure cleanup.
                if (current != null) {
                    if (metadata == null || !sameInode(metadata, current) || !current.regular
                            || current.uid != 0 || (current.mode & 07777) != 0600) throw unsafe();
                    files.unlink(path);
                }
                owned = false;
            }
        }
    }

    private static TransactionRecord decode(byte[] bytes) throws Exception {
        if (bytes == null || bytes.length < 1 || bytes.length > TransactionRecord.MAX_FILE_BYTES) throw invalid();
        return TransactionRecord.decode(bytes);
    }

    private static boolean sameInode(CheckpointStorage.Metadata first, CheckpointStorage.Metadata second) {
        return first.device == second.device && first.inode == second.inode;
    }

    private static void privateFile(CheckpointStorage.Metadata info, long links) throws TransactionBridge.Failure {
        if (info == null || !info.regular || info.uid != 0 || (info.mode & 07777) != 0600 || info.links != links) throw unsafe();
    }

    private interface Work<T> { T run() throws Exception; }

    private static <T> T translate(Work<T> work) throws Exception {
        try {
            return work.run();
        } catch (CheckpointBridge.Failure failure) {
            TransactionBridge.Status status;
            switch (failure.status) {
                case UNSAFE_STORAGE: status = TransactionBridge.Status.UNSAFE_STORAGE; break;
                case BUSY: status = TransactionBridge.Status.BUSY; break;
                case UNAVAILABLE: status = TransactionBridge.Status.UNAVAILABLE; break;
                case INVALID_CHECKPOINT: status = TransactionBridge.Status.INVALID_JOURNAL; break;
                default: status = TransactionBridge.Status.IO_ERROR;
            }
            throw failure(status);
        }
    }

    private static TransactionBridge.Failure invalid() { return failure(TransactionBridge.Status.INVALID_JOURNAL); }
    private static TransactionBridge.Failure unsafe() { return failure(TransactionBridge.Status.UNSAFE_STORAGE); }
    private static TransactionBridge.Failure failure(TransactionBridge.Status status) { return new TransactionBridge.Failure(status); }
}
