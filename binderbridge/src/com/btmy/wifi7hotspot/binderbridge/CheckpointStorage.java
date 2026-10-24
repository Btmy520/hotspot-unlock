package com.btmy.wifi7hotspot.binderbridge;

import java.util.UUID;
import java.util.List;

/** Fixed-path storage policy, separated from Android syscalls for fault-injection tests. */
public final class CheckpointStorage implements CheckpointBackend.Store {
    static final String DIRECTORY = "/data/adb/hotspot-unlock";
    static final String CHECKPOINT = DIRECTORY + "/checkpoint-v1.bin";
    static final String LOCK = DIRECTORY + "/checkpoint-v1.lock";

    public enum OpenMode { READ, READ_WRITE, EXCLUSIVE }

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

    public static final class Exists extends Exception {
        private static final long serialVersionUID = 1L;
    }

    public interface Lock extends AutoCloseable { @Override void close() throws Exception; }
    public interface Handle extends AutoCloseable {
        Metadata metadata() throws Exception;
        byte[] readBounded(int limit) throws Exception;
        void writeAll(byte[] bytes) throws Exception;
        void sync() throws Exception;
        Lock tryLock() throws Exception;
        @Override void close() throws Exception;
    }
    public interface FileSystem {
        /** lstat semantics; missing returns null, never follows a symlink. */
        Metadata metadata(String path) throws Exception;
        boolean makePrivateDirectory(String path) throws Exception;
        /** Every open must use NOFOLLOW and CLOEXEC; EXCLUSIVE creates with mode 0600. */
        Handle open(String path, OpenMode mode) throws Exception;
        /** Atomic no-replace publication. Throws Exists if destination already exists. */
        void linkNew(String from, String to) throws Exception;
        void unlink(String path) throws Exception;
        void syncDirectory(String path) throws Exception;
        /** At most 128 directory entry names; fail rather than silently truncate. */
        List<String> entryNames(String path) throws Exception;
    }

    private final FileSystem files;
    public CheckpointStorage(FileSystem files) { this.files = files; }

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
        @Override public void close() throws Exception {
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
