package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.util.UUID;
import java.util.List;

/**
 * Fixed-path root-private storage policy, decoupled from Android syscalls for fault-injection tests.
 * 中文：固定路径的 Root 私有检查点存储策略，与 Android 系统调用解耦以支持主机故障注入测试。
 */
public final class CheckpointStorage implements CheckpointBackend.Store {
    static final String DIRECTORY = "/data/adb/hotspot-unlock";
    static final String CHECKPOINT = DIRECTORY + "/checkpoint-v1.bin";
    static final String LOCK = DIRECTORY + "/checkpoint-v1.lock";

    /**
     * Supported file open modes for private storage handles.
     * 中文：私有存储句柄支持的文件打开模式。
     */
    public enum OpenMode {
        /** Opens an existing file read-only. 中文：只读模式打开已有文件。 */
        READ,
        /** Opens an existing file for reading and writing. 中文：读写模式打开已有文件。 */
        READ_WRITE,
        /** Exclusively creates a new file with mode {@code 0600}. 中文：以 {@code 0600} 权限独占创建新文件。 */
        EXCLUSIVE
    }

    /**
     * File status snapshot captured from {@code lstat} or {@code fstat} for TOCTOU verification.
     * 中文：来自 {@code lstat}/{@code fstat} 的文件元数据快照，用于防 TOCTOU 身份核验。
     */
    public static final class Metadata {
        final boolean directory;
        final boolean regular;
        final int uid;
        final int gid;
        final int mode;
        final long links;
        final long size;
        final long device;
        final long inode;
        /**
         * Creates an immutable file metadata snapshot from POSIX stat attributes.
         * 中文：基于 POSIX stat 属性构造不可变文件元数据快照。
         */
        public Metadata(boolean directory, boolean regular, int uid, int gid, int mode,
                long links, long size, long device, long inode) {
            this.directory = directory;
            this.regular = regular;
            this.uid = uid;
            this.gid = gid;
            this.mode = mode;
            this.links = links;
            this.size = size;
            this.device = device;
            this.inode = inode;
        }
        boolean sameFile(Metadata other) {
            return other != null && device == other.device && inode == other.inode && size == other.size;
        }
    }

    /**
     * Checked exception signaling that an exclusive create or hard-link destination already exists.
     * 中文：表示独占创建或硬链接目标已存在的受检冲突异常。
     */
    public static final class Exists extends Exception {
        private static final long serialVersionUID = 1L;
    }

    /**
     * Exclusive advisory file lock handle released on {@link #close()}.
     * 中文：独占文件锁句柄，调用 {@link #close()} 时释放锁。
     */
    public interface Lock extends AutoCloseable {
        /** Releases the acquired file lock. 中文：释放已持有的文件锁。 */
        @Override void close() throws IOException;
    }
    /**
     * Opened private file handle supporting bounded I/O, {@code fstat}, {@code fsync}, and locking.
     * 中文：私有文件描述符句柄，支持有界读写、元数据核验、刷盘与非阻塞加锁。
     */
    public interface Handle extends AutoCloseable {
        /** Returns {@code fstat} metadata for this descriptor. 中文：返回当前打开描述符的 {@code fstat} 元数据。 */
        Metadata metadata() throws Exception;
        /** Reads up to {@code limit} bytes; fails if exceeded. 中文：有界读取最多 {@code limit} 字节，超限报错。 */
        byte[] readBounded(int limit) throws Exception;
        /** Writes the full byte array to the file. 中文：将完整字节数组写入文件。 */
        void writeAll(byte[] bytes) throws Exception;
        /** Flushes file data and metadata to durable storage. 中文：将文件数据与元数据同步刷盘。 */
        void sync() throws Exception;
        /** Attempts a non-blocking exclusive lock; returns {@code null} if busy. 中文：尝试非阻塞独占加锁。 */
        Lock tryLock() throws Exception;
        /** Closes the underlying file descriptor and stream. 中文：关闭底层文件描述符与流。 */
        @Override void close() throws IOException;
    }
    /**
     * Low-level filesystem operations abstracted for Android syscalls and host fault-injection doubles.
     * 中文：面向 Android 系统调用与主机故障注入测试的底层文件系统抽象接口。
     */
    public interface FileSystem {
        /**
         * Queries path metadata with {@code lstat} semantics; missing returns {@code null}, never follows symlinks.
         * 中文：按 {@code lstat} 语义读取元数据；不存在返回 {@code null}，绝不跟随符号链接。
         */
        Metadata metadata(String path) throws Exception;
        /**
         * Creates a private directory with mode {@code 0700}; returns {@code false} if already present.
         * 中文：以 {@code 0700} 权限创建私有目录，已存在时返回 {@code false}。
         */
        boolean makePrivateDirectory(String path) throws Exception;
        /**
         * Opens a path with {@code NOFOLLOW} and {@code CLOEXEC}; {@code EXCLUSIVE} creates mode {@code 0600}.
         * 中文：以 {@code NOFOLLOW}/{@code CLOEXEC} 打开路径；{@code EXCLUSIVE} 以 {@code 0600} 权限独占创建。
         */
        Handle open(String path, OpenMode mode) throws Exception;
        /**
         * Performs atomic no-replace hard-link publication; throws {@link Exists} if destination exists.
         * 中文：通过硬链接执行不可覆盖的原子发布，目标已存在时抛出 {@link Exists}。
         */
        void linkNew(String from, String to) throws Exception;
        /** Removes the directory entry at {@code path}. 中文：删除指定路径的目录项。 */
        void unlink(String path) throws Exception;
        /** Flushes directory metadata via {@code fsync}. 中文：对目录元数据执行 {@code fsync} 刷盘。 */
        void syncDirectory(String path) throws Exception;
        /**
         * Lists at most 128 directory entry names, failing rather than silently truncating.
         * 中文：列举最多 128 个目录条目名称，超限时直接失败而不静默截断。
         */
        List<String> entryNames(String path) throws Exception;
    }

    private final FileSystem files;
    /**
     * Creates a checkpoint storage controller backed by the provided filesystem adapter.
     * 中文：使用给定文件系统适配器构造检查点存储策略控制器。
     */
    public CheckpointStorage(FileSystem files) { this.files = files; }

    /**
     * Validates trusted ancestor directories, optionally creates the private folder, and acquires the lock lease.
     * 中文：逐级校验受信任父目录、按需创建私有目录并获取独占锁租约。
     */
    @Override public CheckpointBackend.Lease acquire(boolean create) throws Exception {
        trustedAncestor(files.metadata("/"), false);
        trustedAncestor(files.metadata("/data"), true);
        Metadata adb = files.metadata("/data/adb");
        if (adb == null) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
        trustedAncestor(adb, false);
        if ((adb.mode & 0022) != 0) throw unsafe();
        Metadata directory = files.metadata(DIRECTORY);
        if (directory == null) {
            if (!create) return null;
            if (files.makePrivateDirectory(DIRECTORY)) files.syncDirectory("/data/adb");
            directory = files.metadata(DIRECTORY);
        }
        privateDirectory(directory);

        Handle handle;
        try {
            handle = files.open(LOCK, OpenMode.EXCLUSIVE);
        } catch (Exists existing) {
            handle = files.open(LOCK, OpenMode.READ_WRITE);
        }
        Lock lock = null;
        boolean transferred = false;
        try {
            Metadata lockMetadata = handle.metadata();
            privateFile(lockMetadata);
            if (lockMetadata.size != 0 || !lockMetadata.sameFile(files.metadata(LOCK))) throw unsafe();
            lock = handle.tryLock();
            if (lock == null) throw new CheckpointBridge.Failure(CheckpointBridge.Status.BUSY);
            // Repeat path validation after locking: another process must not swap a lock inode.
            privateDirectory(files.metadata(DIRECTORY));
            if (!lockMetadata.sameFile(files.metadata(LOCK))) throw unsafe();
            CheckpointBackend.Lease result = new FileLease(handle, lock);
            transferred = true;
            return result;
        } finally {
            if (!transferred) {
                try { if (lock != null) lock.close(); } finally { handle.close(); }
            }
        }
    }

    private final class FileLease implements CheckpointBackend.Lease {
        private final Handle lockHandle;
        private final Lock lock;
        private Metadata observed;
        private boolean closed;
        FileLease(Handle lockHandle, Lock lock) { this.lockHandle = lockHandle; this.lock = lock; }

        @Override public byte[] read() throws Exception {
            openLease();
            Metadata path = files.metadata(CHECKPOINT);
            if (path == null) { observed = null; return null; }
            if (path.links == 2) {
                finishPublication(path);
                path = files.metadata(CHECKPOINT);
            }
            privateFile(path);
            if (path.size < 1 || path.size > CheckpointRecord.MAX_FILE_BYTES) throw CheckpointRecord.invalid();
            try (Handle handle = files.open(CHECKPOINT, OpenMode.READ)) {
                Metadata opened = handle.metadata();
                privateFile(opened);
                if (!path.sameFile(opened)) throw unsafe();
                byte[] bytes = handle.readBounded(CheckpointRecord.MAX_FILE_BYTES);
                if (bytes.length != path.size || !opened.sameFile(handle.metadata())
                        || !opened.sameFile(files.metadata(CHECKPOINT))) throw unsafe();
                observed = opened;
                return bytes;
            }
        }

        /** A crash between link and unlink can leave exactly our two names on one complete inode. */
        private void finishPublication(Metadata published) throws Exception {
            privateFile(published, 2);
            if (published.size < 1 || published.size > CheckpointRecord.MAX_FILE_BYTES) throw CheckpointRecord.invalid();
            String pending = null;
            for (String name : files.entryNames(DIRECTORY)) {
                if (!name.matches("checkpoint-v1-[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}\\.pending")) continue;
                String path = DIRECTORY + "/" + name;
                Metadata candidate = files.metadata(path);
                if (!published.sameFile(candidate)) continue;
                privateFile(candidate, 2);
                if (pending != null) throw unsafe();
                pending = path;
            }
            if (pending == null) throw unsafe();
            try (Handle handle = files.open(CHECKPOINT, OpenMode.READ)) {
                Metadata opened = handle.metadata();
                privateFile(opened, 2);
                if (!published.sameFile(opened)) throw unsafe();
                byte[] bytes = handle.readBounded(CheckpointRecord.MAX_FILE_BYTES);
                if (bytes.length != published.size) throw CheckpointRecord.invalid();
                CheckpointRecord.decode(bytes);
                // No unknown format, changed inode or external hard link is ever removed.
                privateFile(files.metadata(pending), 2);
                if (!published.sameFile(files.metadata(pending)) || !published.sameFile(files.metadata(CHECKPOINT))) throw unsafe();
            }
            files.unlink(pending);
            files.syncDirectory(DIRECTORY);
            privateFile(files.metadata(CHECKPOINT));
        }

        @Override public void publish(byte[] record) throws Exception {
            openLease();
            if (record == null || record.length == 0 || record.length > CheckpointRecord.MAX_FILE_BYTES) throw CheckpointRecord.invalid();
            if (files.metadata(CHECKPOINT) != null) throw new CheckpointBridge.Failure(CheckpointBridge.Status.ALREADY_EXISTS);
            String temporary = DIRECTORY + "/checkpoint-v1-" + UUID.randomUUID() + ".pending";
            boolean created = false;
            try {
                try (Handle handle = files.open(temporary, OpenMode.EXCLUSIVE)) {
                    created = true;
                    privateFile(handle.metadata());
                    handle.writeAll(record);
                    handle.sync();
                    Metadata completed = handle.metadata();
                    privateFile(completed);
                    if (completed.size != record.length || !completed.sameFile(files.metadata(temporary))) throw unsafe();
                }
                try {
                    // link() publishes a complete inode and cannot replace an existing checkpoint.
                    files.linkNew(temporary, CHECKPOINT);
                } catch (Exists conflict) {
                    throw new CheckpointBridge.Failure(CheckpointBridge.Status.ALREADY_EXISTS);
                }
                files.unlink(temporary);
                created = false;
                privateFile(files.metadata(CHECKPOINT)); // Publication ends with exactly one link.
                files.syncDirectory(DIRECTORY);
            } finally {
                if (created) files.unlink(temporary);
            }
        }

        @Override public void discard() throws Exception {
            openLease();
            Metadata current = files.metadata(CHECKPOINT);
            privateFile(current);
            if (observed == null || !observed.sameFile(current)) throw unsafe();
            files.unlink(CHECKPOINT);
            files.syncDirectory(DIRECTORY);
            observed = null;
        }

        private void openLease() throws CheckpointBridge.Failure {
            if (closed) throw new CheckpointBridge.Failure(CheckpointBridge.Status.IO_ERROR);
        }
        @Override public void close() throws IOException {
            if (closed) return;
            closed = true;
            try { lock.close(); } finally { lockHandle.close(); }
        }
    }

    private static void trustedAncestor(Metadata info, boolean allowSystem) throws CheckpointBridge.Failure {
        if (info == null || !info.directory || (info.uid != 0 && !(allowSystem && info.uid == 1000))
                || (info.mode & 0002) != 0 || ((info.mode & 0020) != 0 && info.gid != 0
                && !(allowSystem && info.gid == 1000))) throw unsafe();
    }
    private static void privateDirectory(Metadata info) throws CheckpointBridge.Failure {
        if (info == null || !info.directory || info.uid != 0 || (info.mode & 07777) != 0700) throw unsafe();
    }
    private static void privateFile(Metadata info) throws CheckpointBridge.Failure {
        privateFile(info, 1);
    }
    private static void privateFile(Metadata info, long links) throws CheckpointBridge.Failure {
        if (info == null || !info.regular || info.uid != 0 || (info.mode & 07777) != 0600 || info.links != links) throw unsafe();
    }
    private static CheckpointBridge.Failure unsafe() {
        return new CheckpointBridge.Failure(CheckpointBridge.Status.UNSAFE_STORAGE);
    }
}
