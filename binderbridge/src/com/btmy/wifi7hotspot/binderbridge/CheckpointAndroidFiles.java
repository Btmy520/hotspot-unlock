package com.btmy.wifi7hotspot.binderbridge;

import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.system.StructStat;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.FileDescriptor;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/** Android syscall adapter. Fixed storage policy is enforced by CheckpointStorage. */
public final class CheckpointAndroidFiles implements TransactionStorage.FileSystem {
    @Override public CheckpointStorage.Metadata metadata(String path) throws Exception {
        try { return metadata(Os.lstat(path)); }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.ENOENT) return null;
            throw translate(failure);
        }
    }

    @Override public boolean makePrivateDirectory(String path) throws Exception {
        try { Os.mkdir(path, 0700); return true; }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.EEXIST) return false;
            throw translate(failure);
        }
    }

    @Override public CheckpointStorage.Handle open(String path, CheckpointStorage.OpenMode mode) throws Exception {
        int flags = OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC | OsConstants.O_NONBLOCK;
        if (mode == CheckpointStorage.OpenMode.READ) flags |= OsConstants.O_RDONLY;
        else flags |= OsConstants.O_RDWR;
        if (mode == CheckpointStorage.OpenMode.EXCLUSIVE) flags |= OsConstants.O_CREAT | OsConstants.O_EXCL;
        FileDescriptor descriptor;
        try { descriptor = Os.open(path, flags, 0600); }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.EEXIST && mode == CheckpointStorage.OpenMode.EXCLUSIVE) throw new CheckpointStorage.Exists();
            throw translate(failure);
        }
        try { return new AndroidHandle(descriptor, mode == CheckpointStorage.OpenMode.READ); }
        catch (Throwable failure) {
            Os.close(descriptor);
            throw failure;
        }
    }

    @Override public void linkNew(String from, String to) throws Exception {
        try { Os.link(from, to); }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.EEXIST) throw new CheckpointStorage.Exists();
            throw translate(failure);
        }
    }

    /** Transaction updates use same-directory atomic rename while the shared lock is held. */
    @Override public void atomicReplace(String from, String to) throws Exception {
        try { Os.rename(from, to); }
        catch (ErrnoException failure) { throw translate(failure); }
    }

    @Override public void unlink(String path) throws Exception {
        try { Os.remove(path); } catch (ErrnoException failure) { throw translate(failure); }
    }

    @Override public void syncDirectory(String path) throws Exception {
        FileDescriptor descriptor = null;
        try {
            descriptor = Os.open(path, OsConstants.O_RDONLY | OsConstants.O_NOFOLLOW | OsConstants.O_CLOEXEC, 0);
            StructStat opened = Os.fstat(descriptor);
            StructStat pathStat = Os.lstat(path);
            if (!OsConstants.S_ISDIR(opened.st_mode) || opened.st_dev != pathStat.st_dev
                    || opened.st_ino != pathStat.st_ino) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNSAFE_STORAGE);
            Os.fsync(descriptor);
        } catch (ErrnoException failure) {
            throw translate(failure);
        } finally {
            if (descriptor != null) Os.close(descriptor);
        }
    }

    @Override public List<String> entryNames(String path) throws Exception {
        List<String> names = new ArrayList<>();
        try (DirectoryStream<Path> entries = Files.newDirectoryStream(Paths.get(path))) {
            for (Path entry : entries) {
                if (names.size() == 128) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNSAFE_STORAGE);
                names.add(entry.getFileName().toString());
            }
        }
        return names;
    }

    /** Kernel boot identifier is bounded and validated before it enters the private format. */
    public static String bootId() throws Exception {
        byte[] bytes = new byte[38];
        try (FileInputStream stream = new FileInputStream("/proc/sys/kernel/random/boot_id")) {
            int count = 0;
            int read;
            while (count < bytes.length && (read = stream.read(bytes, count, bytes.length - count)) > 0) count += read;
            if (count != 37 || bytes[36] != '\n') throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
            String boot = new String(bytes, 0, 36, StandardCharsets.US_ASCII);
            if (!CheckpointRecord.validBoot(boot)) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNAVAILABLE);
            return boot;
        }
    }

    private static CheckpointStorage.Metadata metadata(StructStat stat) {
        return new CheckpointStorage.Metadata(OsConstants.S_ISDIR(stat.st_mode), OsConstants.S_ISREG(stat.st_mode),
                stat.st_uid, stat.st_gid, stat.st_mode, stat.st_nlink, stat.st_size, stat.st_dev, stat.st_ino);
    }

    private static CheckpointBridge.Failure translate(ErrnoException failure) {
        boolean unsafe = failure.errno == OsConstants.ELOOP || failure.errno == OsConstants.EACCES
                || failure.errno == OsConstants.EPERM || failure.errno == OsConstants.EISDIR;
        return new CheckpointBridge.Failure(unsafe ? CheckpointBridge.Status.UNSAFE_STORAGE : CheckpointBridge.Status.IO_ERROR);
    }

    private static final class AndroidHandle implements CheckpointStorage.Handle {
        private final FileDescriptor descriptor;
        private final Closeable stream;
        private final FileChannel channel;
        AndroidHandle(FileDescriptor descriptor, boolean readOnly) {
            this.descriptor = descriptor;
            if (readOnly) {
                FileInputStream input = new FileInputStream(descriptor);
                stream = input;
                channel = input.getChannel();
            } else {
                FileOutputStream output = new FileOutputStream(descriptor);
                stream = output;
                channel = output.getChannel();
            }
        }
        @Override public CheckpointStorage.Metadata metadata() throws Exception {
            try { return CheckpointAndroidFiles.metadata(Os.fstat(descriptor)); }
            catch (ErrnoException failure) { throw translate(failure); }
        }
        @Override public byte[] readBounded(int limit) throws Exception {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            ByteBuffer buffer = ByteBuffer.allocate(4096);
            while (true) {
                int read = channel.read(buffer);
                if (read < 0) return out.toByteArray();
                if (read == 0 || out.size() + read > limit) throw CheckpointRecord.invalid();
                out.write(buffer.array(), 0, read);
                buffer.clear();
            }
        }
        @Override public void writeAll(byte[] bytes) throws IOException {
            ByteBuffer buffer = ByteBuffer.wrap(bytes);
            while (buffer.hasRemaining()) if (channel.write(buffer) <= 0) throw new IOException("Incomplete private write");
        }
        @Override public void sync() throws Exception {
            try { Os.fsync(descriptor); } catch (ErrnoException failure) { throw translate(failure); }
        }
        @Override public CheckpointStorage.Lock tryLock() throws IOException {
            final FileLock lock;
            try { lock = channel.tryLock(); }
            catch (OverlappingFileLockException busy) { return null; }
            return lock == null ? null : lock::release;
        }
        @Override public void close() throws IOException { stream.close(); }
    }
}
