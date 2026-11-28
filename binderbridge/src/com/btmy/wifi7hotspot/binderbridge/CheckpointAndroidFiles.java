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

/**
 * Android syscall adapter for private checkpoint and transaction storage.
 * Fixed storage policies are enforced by {@link CheckpointStorage} and {@link TransactionStorage}.
 * 中文：私有检查点与事务存储的 Android 系统调用适配器，路径与权限策略由上层存储类强制执行。
 */
public final class CheckpointAndroidFiles implements TransactionStorage.FileSystem {
    /**
     * Queries file metadata using {@code lstat} without following symlinks; returns {@code null} if missing.
     * 中文：按 {@code lstat} 语义获取路径元数据且不跟随符号链接，路径不存在时返回 {@code null}。
     */
    @Override public CheckpointStorage.Metadata metadata(String path) throws Exception {
        try { return metadata(Os.lstat(path)); }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.ENOENT) return null;
            throw translate(failure);
        }
    }

    /**
     * Creates a root-private directory with mode {@code 0700}; returns {@code false} if it already exists.
     * 中文：以 {@code 0700} 权限创建私有目录，目录已存在时返回 {@code false}。
     */
    @Override public boolean makePrivateDirectory(String path) throws Exception {
        try { Os.mkdir(path, 0700); return true; }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.EEXIST) return false;
            throw translate(failure);
        }
    }

    /**
     * Opens a file with {@code O_NOFOLLOW}, {@code O_CLOEXEC}, and {@code O_NONBLOCK} using mode {@code 0600}.
     * 中文：使用 {@code O_NOFOLLOW}、{@code O_CLOEXEC} 与 {@code O_NONBLOCK} 按 {@code 0600} 权限打开文件。
     */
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

    /**
     * Creates a hard link to publish a new file without replacing an existing destination.
     * 中文：通过硬链接原子发布新文件，目标路径已存在时抛出冲突异常且绝不覆盖。
     */
    @Override public void linkNew(String from, String to) throws Exception {
        try { Os.link(from, to); }
        catch (ErrnoException failure) {
            if (failure.errno == OsConstants.EEXIST) throw new CheckpointStorage.Exists();
            throw translate(failure);
        }
    }

    /**
     * Atomically replaces the target file via same-directory {@code rename} while holding the shared lock.
     * 中文：在持有共享锁的前提下通过同目录 {@code rename} 原子替换事务文件。
     */
    @Override public void atomicReplace(String from, String to) throws Exception {
        try { Os.rename(from, to); }
        catch (ErrnoException failure) { throw translate(failure); }
    }

    /**
     * Removes the directory entry at the given path.
     * 中文：删除指定路径对应的目录项。
     */
    @Override public void unlink(String path) throws Exception {
        try { Os.remove(path); } catch (ErrnoException failure) { throw translate(failure); }
    }

    /**
     * Verifies directory identity against {@code lstat} and flushes directory metadata with {@code fsync}.
     * 中文：核对打开描述符与 {@code lstat} 指向同一目录后执行 {@code fsync} 刷盘。
     */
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

    /**
     * Lists up to 128 entry names in a directory, failing closed instead of silently truncating.
     * 中文：列举目录内最多 128 个条目名称，超出上限时直接报错而不静默截断。
     */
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

    /**
     * Reads and validates the kernel boot UUID before it enters the private record format.
     * 中文：有界读取并校验内核启动 UUID，确保其合法后再写入私有持久化格式。
     */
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
