package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** Storage fault injection uses complete records, live inode identities and the actual shared lock policy. */
public final class TransactionStorageTest {
    private static final String BUILD = "fixture/build";
    private static final String BOOT = "11111111-2222-3333-4444-555555555555";
    private static final String ID = "aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee";
    private static final String PENDING = CheckpointStorage.DIRECTORY
            + "/transaction-v1-aaaaaaaa-bbbb-cccc-dddd-eeeeeeeeeeee.pending";
    private static int assertions;

    public static void main(String[] args) throws Exception {
        lifecycle(); sharedLock(); initialPublication(); replacementGuards(); concurrentChanges();
        publicationRecovery(); faults(); unsafePaths(); cleanupOwnership();
        System.out.println("PASS: " + assertions + " transaction storage assertions");
    }

    private static void lifecycle() throws Exception {
        Files files = new Files();
        check(new TransactionStorage(files).acquire(false) == null, "absent storage is observational");
        files.base.directory();
        CheckpointBridgeTest.Node standalone = files.put(CheckpointStorage.CHECKPOINT, new byte[]{17, 18});
        byte[] prepared = record().encode();
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(true)) {
            check(lease.read() == null, "new journal absent");
            lease.publish(prepared);
            equal(prepared, lease.read(), "published bytes");
            byte[] intent = record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode();
            lease.replace(prepared, intent);
            equal(intent, lease.read(), "atomic replacement");
            check(files.base.pending() == 0, "no temporary names after success");
            check(files.base.stat(files.base.nodes.get(TransactionStorage.JOURNAL)).links == 1, "one published link");
            lease.discard(intent);
            check(lease.read() == null, "guarded discard");
            check(files.base.nodes.get(CheckpointStorage.CHECKPOINT) == standalone, "standalone checkpoint untouched");
            equal(new byte[]{17, 18}, standalone.bytes, "standalone contents untouched");
        }
        released(files);
    }

    private static void sharedLock() throws Exception {
        Files files = new Files();
        try (CheckpointBackend.Lease checkpoint = new CheckpointStorage(files).acquire(true)) {
            expect(TransactionBridge.Status.BUSY, () -> new TransactionStorage(files).acquire(true));
            check(files.base.locked, "busy transaction does not release checkpoint lock");
        }
        try (TransactionBackend.Lease transaction = new TransactionStorage(files).acquire(true)) {
            try {
                new CheckpointStorage(files).acquire(false);
                throw new AssertionError("checkpoint lock accepted concurrent transaction");
            } catch (CheckpointBridge.Failure busy) {
                check(busy.status == CheckpointBridge.Status.BUSY, "checkpoint shares transaction lock");
            }
        }
        released(files);
    }

    private static void initialPublication() throws Exception {
        Files files = new Files();
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(true)) {
            byte[] prepared = record().encode();
            expect(TransactionBridge.Status.INVALID_JOURNAL,
                    () -> lease.publish(record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode()));
            expect(TransactionBridge.Status.INVALID_JOURNAL, () -> lease.publish(new byte[135001]));
            lease.publish(prepared);
            expect(TransactionBridge.Status.ALREADY_EXISTS, () -> lease.publish(prepared));
            equal(prepared, lease.read(), "existing record never overwritten by prepare");
        }
        released(files);
        Files conflict = new Files();
        try (TransactionBackend.Lease lease = new TransactionStorage(conflict).acquire(true)) {
            conflict.base.conflict = true;
            expect(TransactionBridge.Status.ALREADY_EXISTS, () -> lease.publish(record().encode()));
            equal(new byte[]{99}, conflict.base.nodes.get(TransactionStorage.JOURNAL).bytes, "link no-replace retains competitor");
            check(conflict.base.pending() == 0, "no-replace conflict removes own temp");
        }
        released(conflict);
    }

    private static void replacementGuards() throws Exception {
        Files files = existing();
        byte[] original = record().encode();
        byte[] next = record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode();
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
            expect(TransactionBridge.Status.CONFLICT, () -> lease.replace(original, next));
            lease.read();
            List<TransactionRecord> invalid = Arrays.asList(
                    changed("bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee", BUILD, 2, new byte[]{1}, new byte[]{2}),
                    changed(ID, BUILD, 3, new byte[]{1}, new byte[]{2}),
                    changed(ID, "different/build", 2, new byte[]{1}, new byte[]{2}),
                    changed(ID, BUILD, 2, new byte[]{9}, new byte[]{2}),
                    changed(ID, BUILD, 2, new byte[]{1}, new byte[]{9}));
            for (TransactionRecord wrong : invalid) {
                expect(TransactionBridge.Status.INVALID_JOURNAL, () -> lease.replace(original, wrong.encode()));
                equal(original, files.journal().bytes, "invalid successor preserves current bytes");
            }
            lease.replace(original, next);
            expect(TransactionBridge.Status.CONFLICT, () -> lease.discard(original));
            equal(next, files.journal().bytes, "stale revision cannot delete current");
        }
        released(files);
    }

    private static void concurrentChanges() throws Exception {
        for (String race : Arrays.asList("inode", "content", "id", "directory", "lock")) {
            Files files = existing();
            byte[] expected = record().encode();
            byte[] next = record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode();
            try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
                lease.read();
                files.afterTempSync = () -> {
                    if (race.equals("inode")) files.put(TransactionStorage.JOURNAL, expected);
                    if (race.equals("content")) files.journal().bytes = record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode();
                    if (race.equals("id")) files.journal().bytes = changed(
                            "bbbbbbbb-bbbb-cccc-dddd-eeeeeeeeeeee", BUILD, 2, new byte[]{1}, new byte[]{2}).encode();
                    if (race.equals("directory")) files.base.directory();
                    if (race.equals("lock")) files.put(CheckpointStorage.LOCK, new byte[0]);
                };
                expect(race.equals("directory") || race.equals("lock")
                                ? TransactionBridge.Status.UNSAFE_STORAGE : TransactionBridge.Status.CONFLICT,
                        () -> lease.replace(expected, next));
                check(files.renames == 0, "concurrent " + race + " never reaches rename");
                check(files.base.pending() == 0, "owned temp cleaned after " + race);
            }
            released(files);
        }
        Files files = existing();
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
            byte[] expected = lease.read();
            files.put(TransactionStorage.JOURNAL, expected); // Same bytes, different inode.
            expect(TransactionBridge.Status.CONFLICT, () -> lease.discard(expected));
            equal(expected, files.journal().bytes, "same-byte inode swap not deleted");
        }
        released(files);
    }

    private static void publicationRecovery() throws Exception {
        Files files = existing();
        files.base.nodes.put(PENDING, files.journal());
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
            equal(record().encode(), lease.read(), "interrupted initial publication recovered");
            check(!files.base.nodes.containsKey(PENDING), "known duplicate name removed");
            check(files.base.stat(files.journal()).links == 1, "published inode retained");
        }
        released(files);
        for (String situation : Arrays.asList("unknown_name", "corrupt", "three_links", "advanced_phase", "too_many")) {
            Files invalid = existing();
            String pending = situation.equals("unknown_name") ? CheckpointStorage.DIRECTORY + "/foreign" : PENDING;
            invalid.base.nodes.put(pending, invalid.journal());
            if (situation.equals("corrupt")) invalid.journal().bytes = new byte[]{1, 2, 3};
            if (situation.equals("three_links")) invalid.base.nodes.put(PENDING + ".other", invalid.journal());
            if (situation.equals("advanced_phase")) invalid.journal().bytes = record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode();
            if (situation.equals("too_many")) invalid.tooManyEntries = true;
            try (TransactionBackend.Lease lease = new TransactionStorage(invalid).acquire(false)) {
                expect(situation.equals("corrupt") || situation.equals("advanced_phase")
                                ? TransactionBridge.Status.INVALID_JOURNAL : TransactionBridge.Status.UNSAFE_STORAGE,
                        lease::read);
                check(invalid.base.nodes.containsKey(pending), "unknown recovery material preserved: " + situation);
            }
            released(invalid);
        }
    }

    private static void faults() throws Exception {
        for (String point : Arrays.asList("write", "file_sync", "rename", "rename_after", "dir_sync")) {
            Files files = existing();
            byte[] original = record().encode();
            byte[] next = record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode();
            try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
                lease.read();
                files.base.failure = point;
                ioFailure(() -> lease.replace(original, next));
                byte[] actual = files.journal().bytes;
                equal(point.equals("rename_after") || point.equals("dir_sync") ? next : original,
                        actual, "failure leaves complete old/new journal at " + point);
                TransactionRecord.decode(actual);
                check(files.base.pending() == 0, "fault removes own pending " + point);
            }
            released(files);
        }
        Files files = existing();
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
            byte[] expected = lease.read();
            files.base.failure = "dir_sync";
            ioFailure(() -> lease.discard(expected));
            check(!files.base.nodes.containsKey(TransactionStorage.JOURNAL), "delete sync failure remains observable as absent");
        }
        released(files);
    }

    private static void unsafePaths() throws Exception {
        for (String kind : Arrays.asList("owner", "mode", "symlink", "large", "corrupt")) {
            Files files = existing();
            if (kind.equals("owner")) files.journal().uid = 2000;
            if (kind.equals("mode")) files.journal().mode = 0644;
            if (kind.equals("symlink")) files.journal().regular = false;
            if (kind.equals("large")) files.journal().bytes = new byte[135001];
            if (kind.equals("corrupt")) files.journal().bytes = new byte[]{3, 4, 5};
            try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
                expect(kind.equals("large") || kind.equals("corrupt")
                        ? TransactionBridge.Status.INVALID_JOURNAL : TransactionBridge.Status.UNSAFE_STORAGE, lease::read);
                check(files.journal() != null, "invalid file preserved " + kind);
            }
            released(files);
        }
        Files root = new Files();
        root.base.nodes.get("/data/adb").uid = 2000;
        expect(TransactionBridge.Status.UNSAFE_STORAGE, () -> new TransactionStorage(root).acquire(true));
        released(root);
    }

    private static void cleanupOwnership() throws Exception {
        Files files = existing();
        byte[] expected = record().encode();
        try (TransactionBackend.Lease lease = new TransactionStorage(files).acquire(false)) {
            lease.read();
            files.replaceTemporary = true;
            expect(TransactionBridge.Status.UNSAFE_STORAGE,
                    () -> lease.replace(expected, record().withPhase(TransactionBridge.Phase.APPLY_INTENT).encode()));
            check(files.renames == 0 && files.base.pending() == 1, "foreign temp retained, never renamed/deleted");
            equal(expected, files.journal().bytes, "foreign temp leaves journal intact");
        }
        released(files);
    }

    private static TransactionRecord record() throws Exception {
        return new TransactionRecord(BUILD, BOOT, ID, TransactionBridge.Phase.PREPARED, 1,
                true, false, new byte[]{1}, new byte[]{2});
    }
    private static TransactionRecord changed(String id, String build, long revision, byte[] original, byte[] candidate) throws Exception {
        return new TransactionRecord(build, BOOT, id, TransactionBridge.Phase.APPLY_INTENT, revision,
                true, false, original, candidate);
    }
    private static Files existing() throws Exception {
        Files files = new Files();
        files.base.directory();
        files.put(TransactionStorage.JOURNAL, record().encode());
        return files;
    }
    private interface Work { void run() throws Exception; }
    private static void expect(TransactionBridge.Status status, Work work) throws Exception {
        try { work.run(); throw new AssertionError("Expected " + status); }
        catch (TransactionBridge.Failure expected) { check(expected.status == status, "expected " + status + ", got " + expected.status); }
    }
    private static void ioFailure(Work work) throws Exception {
        try { work.run(); throw new AssertionError("Expected I/O failure"); }
        catch (IOException expected) { assertions++; }
    }
    private static void released(Files files) { check(files.base.handles == 0 && !files.base.locked, "all handles and lock released"); }
    private static void equal(byte[] expected, byte[] actual, String message) { check(Arrays.equals(expected, actual), message); }
    private static void check(boolean condition, String message) { assertions++; if (!condition) throw new AssertionError(message); }

    private static final class Files implements TransactionStorage.FileSystem {
        final CheckpointBridgeTest.FakeFiles base = new CheckpointBridgeTest.FakeFiles();
        Work afterTempSync;
        boolean replaceTemporary, tooManyEntries;
        int renames;
        CheckpointBridgeTest.Node put(String path, byte[] bytes) {
            CheckpointBridgeTest.Node node = base.node(false, 0, 0, 0600);
            node.bytes = bytes.clone(); base.nodes.put(path, node); return node;
        }
        CheckpointBridgeTest.Node journal() { return base.nodes.get(TransactionStorage.JOURNAL); }
        @Override public CheckpointStorage.Metadata metadata(String path) throws Exception { return base.metadata(path); }
        @Override public boolean makePrivateDirectory(String path) throws Exception { return base.makePrivateDirectory(path); }
        @Override public CheckpointStorage.Handle open(String path, CheckpointStorage.OpenMode mode) throws Exception {
            CheckpointStorage.Handle handle = base.open(path, mode);
            return new CheckpointStorage.Handle() {
                @Override public CheckpointStorage.Metadata metadata() throws Exception { return handle.metadata(); }
                @Override public byte[] readBounded(int limit) throws Exception { return handle.readBounded(limit); }
                @Override public void writeAll(byte[] bytes) throws Exception { handle.writeAll(bytes); }
                @Override public void sync() throws Exception {
                    handle.sync();
                    if (path.endsWith(".pending")) {
                        if (replaceTemporary) put(path, new byte[]{42});
                        if (afterTempSync != null) { Work callback = afterTempSync; afterTempSync = null; callback.run(); }
                    }
                }
                @Override public CheckpointStorage.Lock tryLock() throws Exception { return handle.tryLock(); }
                @Override public void close() throws IOException { handle.close(); }
            };
        }
        @Override public void linkNew(String from, String to) throws Exception { base.linkNew(from, to); }
        @Override public void atomicReplace(String from, String to) throws Exception {
            base.fault("rename");
            CheckpointBridgeTest.Node node = base.nodes.remove(from);
            if (node == null || !base.nodes.containsKey(to)) throw new IOException("Invalid rename fixture");
            base.nodes.put(to, node); renames++;
            base.fault("rename_after");
        }
        @Override public void unlink(String path) throws Exception { base.unlink(path); }
        @Override public void syncDirectory(String path) throws Exception { base.syncDirectory(path); }
        @Override public List<String> entryNames(String path) throws Exception {
            if (!tooManyEntries) return base.entryNames(path);
            List<String> entries = new ArrayList<>();
            for (int i = 0; i < 129; i++) entries.add("foreign-" + i);
            return entries;
        }
    }
}
