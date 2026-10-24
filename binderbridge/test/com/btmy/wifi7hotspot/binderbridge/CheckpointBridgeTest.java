package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.*;

/** Real handler, private format, storage policy and Parcel reflection with synthetic data. */
public final class CheckpointBridgeTest {
    static final String BUILD = "synthetic/device:16/test:user/keys";
    static final String BOOT = "00112233-4455-6677-8899-aabbccddeeff";
    static final String OTHER_BOOT = "10112233-4455-6677-8899-aabbccddeeff";
    static final byte[] PRIVATE = "PRIVATE_SSID_PASSWORD_SENTINEL".getBytes(StandardCharsets.US_ASCII);
    static final String PENDING = CheckpointStorage.DIRECTORY + "/checkpoint-v1-" + BOOT + ".pending";
    static int assertions;

    public static void main(String[] args) throws Exception {
        gates(); lifecycle(); records(); paths(); publication(); parcel();
        System.err.println("PASS: " + assertions + " checkpoint bridge assertions");
    }
    static Map<String, Object> request(Object op) {
        Map<String, Object> m = new HashMap<>(); m.put("op", "mlo_checkpoint"); m.put("operation", op); return m;
    }
    static String run(Map<String, ?> request, int uid, CheckpointBridge.Factory factory) {
        String json = CheckpointBridge.execute(request, uid, factory).toJson();
        check(!json.contains("PRIVATE") && !json.contains(BUILD) && !json.contains(BOOT), "private output");
        System.out.println(json); return json;
    }
    static void expect(String json, String status) {
        check(json.contains("\"status\":\"" + status + "\""), status + ": " + json);
    }
    static void gates() {
        final int[] calls = {0};
        CheckpointBridge.Factory factory = () -> { calls[0]++; return null; };
        for (Object op : new Object[]{null, 1, true, "CREATE", " create", "check ", "restore", PRIVATE}) {
            String json = run(request(op), 0, factory); expect(json, "invalid_request");
            check(json.contains("\"operation\":null"), "invalid operation is null");
        }
        expect(run(null, 0, factory), "invalid_request");
        Map<String, Object> extra = request("create"); extra.put("path", "PRIVATE");
        expect(run(extra, 0, factory), "invalid_request");
        extra = request("status"); extra.put("op", "MLO_CHECKPOINT");
        expect(run(extra, 0, factory), "invalid_request");
        for (String op : new String[]{"create", "status", "check", "discard"})
            for (int uid : new int[]{1, 1000, 2000, Integer.MAX_VALUE})
                expect(run(request(op), uid, factory), "root_required");
        check(calls[0] == 0, "gates before factory");
        expect(run(request("status"), 0, factory), "unavailable");
        expect(run(request("status"), 0, () -> { throw new IOException("PRIVATE"); }), "io_error");
        expect(run(request("status"), 0, () -> { throw new RuntimeException("PRIVATE"); }), "unavailable");
        expect(run(request("status"), 0, () -> op -> new CheckpointBridge.Result(CheckpointBridge.Status.CREATED, true, 3)), "unavailable");
    }
    static void lifecycle() throws Exception {
        Fixture f = new Fixture();
        for (String op : new String[]{"status", "check", "discard"}) expect(f.run(op), "absent");
        check(f.config.reads == 0, "absent has no framework read");
        expect(f.run("create"), "created"); check(f.config.reads == 2, "second read before publication");
        byte[] saved = f.files.nodes.get(CheckpointStorage.CHECKPOINT).bytes.clone();
        expect(f.run("create"), "already_exists");
        check(f.config.reads == 2 && Arrays.equals(saved, f.files.nodes.get(CheckpointStorage.CHECKPOINT).bytes), "no overwrite");
        expect(f.run("status"), "present"); check(f.config.reads == 2 && f.config.validations == 1, "status only validates saved bytes");
        check(f.run("check").contains("\"configuration_match\":true"), "matching check");
        f.config.bytes = new byte[]{1};
        check(f.run("check").contains("\"configuration_match\":false"), "changed check");
        int reads = f.config.reads;
        f.boot = OTHER_BOOT;
        expect(f.run("status"), "incompatible_checkpoint"); expect(f.run("check"), "incompatible_checkpoint");
        expect(f.run("discard"), "discarded"); check(f.config.reads == reads, "stale check/discard no service read");
        expect(f.run("status"), "absent"); check(!f.files.locked, "lock released");
        f = new Fixture(); f.config.race = true; expect(f.run("create"), "unavailable");
        check(!f.files.nodes.containsKey(CheckpointStorage.CHECKPOINT), "race not published");
        f = new Fixture(); expect(f.run("create"), "created"); f.build += "-updated";
        expect(f.run("status"), "incompatible_checkpoint"); expect(f.run("discard"), "discarded");
        f = new Fixture(); expect(f.run("create"), "created"); f.config.invalid = true;
        expect(f.run("status"), "invalid_checkpoint"); expect(f.run("check"), "invalid_checkpoint");
        expect(f.run("discard"), "discarded");
    }
    static void records() throws Exception {
        byte[] file = new CheckpointRecord(BUILD, BOOT, PRIVATE).encode();
        check(Arrays.equals(CheckpointRecord.decode(file).parcel(), PRIVATE), "record roundtrip");
        byte[] copy = CheckpointRecord.decode(file).parcel(); copy[0] = 0;
        check(Arrays.equals(CheckpointRecord.decode(file).parcel(), PRIVATE), "defensive copy");
        for (byte[] invalid : new byte[][]{null, new byte[0], new byte[10], Arrays.copyOf(file, file.length - 1),
                Arrays.copyOf(file, file.length + 1), new byte[CheckpointRecord.MAX_FILE_BYTES + 1]}) rejectRecord(invalid);
        for (int i : new int[]{0, 8, 10, file.length - 33, file.length - 1}) {
            byte[] bad = file.clone(); bad[i] ^= 1; rejectRecord(bad);
        }
        byte[] unknown = file.clone(); unknown[7] = '2'; rehash(unknown); rejectRecord(unknown);
        byte[] bad = file.clone(); bad[8] = 127; rehash(bad); rejectRecord(bad);
        bad = file.clone(); bad[10 + BUILD.length()] = 'g'; rehash(bad); rejectRecord(bad);
        for (byte[] value : new byte[][]{null, new byte[0], new byte[65537]}) {
            try { new CheckpointRecord(BUILD, BOOT, value); throw new AssertionError("length"); }
            catch (CheckpointBridge.Failure expected) { check(true, "invalid length"); }
        }
        check(new CheckpointRecord(BUILD, BOOT, new byte[65536]).encode().length <= CheckpointRecord.MAX_FILE_BYTES, "max fits");
        Fixture f = new Fixture(); expect(f.run("create"), "created");
        f.files.nodes.get(CheckpointStorage.CHECKPOINT).bytes = unknown;
        for (String op : new String[]{"create", "status", "check", "discard"}) expect(f.run(op), "invalid_checkpoint");
        check(f.files.nodes.containsKey(CheckpointStorage.CHECKPOINT), "unknown file retained");
    }
    static void paths() throws Exception {
        for (String path : new String[]{"/", "/data", "/data/adb", CheckpointStorage.DIRECTORY}) {
            Fixture f = new Fixture(); f.files.directory(); f.files.nodes.get(path).directory = false;
            expect(f.run("create"), "unsafe_storage");
            f = new Fixture(); f.files.directory(); f.files.nodes.get(path).uid = 2000;
            expect(f.run("create"), "unsafe_storage");
        }
        for (int mode : new int[]{0777, 0755, 01700, 02700}) {
            Fixture f = new Fixture(); f.files.directory(); f.files.nodes.get(CheckpointStorage.DIRECTORY).mode = mode;
            expect(f.run("create"), "unsafe_storage");
        }
        Fixture f = new Fixture(); f.files.nodes.remove("/data/adb"); expect(f.run("create"), "unavailable");
        f = new Fixture(); f.files.nodes.get("/data").mode = 0773; expect(f.run("create"), "unsafe_storage");
        f = new Fixture(); f.files.nodes.get("/data").gid = 2000; expect(f.run("create"), "unsafe_storage");
        f = new Fixture(); f.files.locked = true; expect(f.run("create"), "busy"); check(f.config.reads == 0, "busy no read");
        for (int mode : new int[]{0644, 0660, 04600}) {
            f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.get(CheckpointStorage.CHECKPOINT).mode = mode;
            expect(f.run("status"), "unsafe_storage"); expect(f.run("discard"), "unsafe_storage");
        }
        f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.get(CheckpointStorage.CHECKPOINT).uid = 1000;
        expect(f.run("discard"), "unsafe_storage");
        f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.get(CheckpointStorage.CHECKPOINT).regular = false;
        expect(f.run("status"), "unsafe_storage");
        f = new Fixture(); expect(f.run("create"), "created");
        f.files.nodes.get(CheckpointStorage.CHECKPOINT).bytes = new byte[CheckpointRecord.MAX_FILE_BYTES + 1];
        expect(f.run("discard"), "invalid_checkpoint");
        f = new Fixture(); expect(f.run("create"), "created"); f.files.swap = true; expect(f.run("check"), "unsafe_storage");
        f = new Fixture(); expect(f.run("create"), "created"); f.files.shortRead = true; expect(f.run("check"), "unsafe_storage");
        f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.get(CheckpointStorage.LOCK).bytes = new byte[]{1};
        expect(f.run("check"), "unsafe_storage");
    }
    static void publication() throws Exception {
        for (String point : new String[]{"write", "file_sync", "link"}) {
            Fixture f = new Fixture(); f.files.failure = point; expect(f.run("create"), "io_error");
            check(!f.files.nodes.containsKey(CheckpointStorage.CHECKPOINT) && f.files.pending() == 0 && !f.files.locked, "failed publish cleans owned temp");
        }
        Fixture f = new Fixture(); f.files.failure = "dir_sync"; expect(f.run("create"), "io_error");
        check(!f.files.nodes.containsKey(CheckpointStorage.CHECKPOINT), "parent sync failure prevents publication");
        f = new Fixture(); f.files.directory(); f.files.failure = "dir_sync"; expect(f.run("create"), "io_error");
        check(f.files.nodes.containsKey(CheckpointStorage.CHECKPOINT), "published data retained on sync failure");
        f.files.failure = null; expect(f.run("status"), "present");
        f = new Fixture(); f.files.conflict = true; expect(f.run("create"), "already_exists");
        check(Arrays.equals(f.files.nodes.get(CheckpointStorage.CHECKPOINT).bytes, new byte[]{99}) && f.files.pending() == 0, "atomic no replace");
        f = new Fixture(); expect(f.run("create"), "created");
        f.files.nodes.put(PENDING, f.files.nodes.get(CheckpointStorage.CHECKPOINT)); expect(f.run("status"), "present");
        check(!f.files.nodes.containsKey(PENDING), "interrupted publish finalized");
        f = new Fixture(); expect(f.run("create"), "created"); f.boot = OTHER_BOOT;
        f.files.nodes.put(PENDING, f.files.nodes.get(CheckpointStorage.CHECKPOINT)); expect(f.run("discard"), "discarded");
        check(!f.files.nodes.containsKey(PENDING), "stale publication safely finalized");
        for (String name : new String[]{"foreign", "checkpoint-v1-invalid.pending"}) {
            f = new Fixture(); expect(f.run("create"), "created");
            String path = CheckpointStorage.DIRECTORY + "/" + name;
            f.files.nodes.put(path, f.files.nodes.get(CheckpointStorage.CHECKPOINT)); expect(f.run("status"), "unsafe_storage");
            check(f.files.nodes.containsKey(path), "unknown hardlink retained");
        }
        f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.put(PENDING, f.files.nodes.get(CheckpointStorage.CHECKPOINT));
        f.files.nodes.put(CheckpointStorage.DIRECTORY + "/third", f.files.nodes.get(CheckpointStorage.CHECKPOINT));
        expect(f.run("discard"), "unsafe_storage"); check(f.files.nodes.containsKey(PENDING), "three links not repaired");
        f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.get(CheckpointStorage.CHECKPOINT).bytes[0] ^= 1;
        f.files.nodes.put(PENDING, f.files.nodes.get(CheckpointStorage.CHECKPOINT)); expect(f.run("discard"), "invalid_checkpoint");
        check(f.files.nodes.containsKey(PENDING), "corrupt publication retained");
        f = new Fixture(); expect(f.run("create"), "created"); f.files.nodes.put(PENDING, f.files.nodes.get(CheckpointStorage.CHECKPOINT));
        f.files.tooMany = true; expect(f.run("status"), "unsafe_storage"); check(f.files.nodes.containsKey(PENDING), "bounded listing");
    }
    static void parcel() throws Exception {
        FakeParcel.reset(); final int[] reads = {0};
        CheckpointParcel codec = new CheckpointParcel(() -> { reads[0]++; return new FakeService(); },
                FakeConfiguration.class, FakeParcel.class, FakeCreator.class);
        check(Arrays.equals(codec.read(), PRIVATE), "reflection codec full bytes");
        check(FakeParcel.obtains == FakeParcel.recycles, "all parcels recycled");
        int before = reads[0]; codec.validate(PRIVATE); check(reads[0] == before, "validate never looks up service");
        for (String fault : new String[]{"fd", "oversize", "empty", "wrong_bytes", "trailing", "roundtrip", "creator_null", "obtain_null"}) {
            FakeParcel.reset(); FakeParcel.fault = fault;
            try { codec.read(); throw new AssertionError("accepted " + fault); }
            catch (CheckpointBridge.Failure expected) { check(expected.status == CheckpointBridge.Status.INVALID_CHECKPOINT, "invalid parcel"); }
            check(FakeParcel.recycles == FakeParcel.obtains - ("obtain_null".equals(fault) ? 1 : 0), "recycles failure " + fault);
        }
        FakeParcel.reset();
        for (byte[] bytes : new byte[][]{null, new byte[0], new byte[65537]}) {
            try { codec.validate(bytes); throw new AssertionError("size"); }
            catch (CheckpointBridge.Failure expected) { check(true, "size gated"); }
        }
        check(FakeParcel.obtains == 0, "invalid sizes before allocation");
    }
    public interface FakeCreator { Object createFromParcel(FakeParcel p); }
    public static final class FakeConfiguration {
        public static final FakeCreator CREATOR = p -> {
            if ("creator_null".equals(FakeParcel.fault)) return null;
            p.remaining = "trailing".equals(FakeParcel.fault) ? 1 : 0;
            return new FakeConfiguration("roundtrip".equals(FakeParcel.fault) ? new byte[]{1} : p.bytes);
        };
        final byte[] bytes;
        FakeConfiguration(byte[] bytes) { this.bytes = bytes; }
        public void writeToParcel(FakeParcel p, int flags) { p.bytes = bytes.clone(); }
    }
    public static final class FakeService { public FakeConfiguration getSoftApConfiguration() { return new FakeConfiguration(PRIVATE); } }
    public static final class FakeParcel {
        static String fault; static int obtains, recycles; byte[] bytes; int remaining;
        static void reset() { fault = null; obtains = recycles = 0; }
        public static FakeParcel obtain() { obtains++; return "obtain_null".equals(fault) ? null : new FakeParcel(); }
        public void recycle() { recycles++; }
        public boolean hasFileDescriptors() { return "fd".equals(fault); }
        public int dataSize() { return "oversize".equals(fault) ? 65537 : "empty".equals(fault) ? 0 : bytes.length; }
        public byte[] marshall() { return "wrong_bytes".equals(fault) ? new byte[1] : bytes.clone(); }
        public void unmarshall(byte[] raw, int offset, int count) { bytes = Arrays.copyOfRange(raw, offset, offset + count); }
        public void setDataPosition(int position) { if (position != 0) throw new AssertionError(); }
        public int dataAvail() { return remaining; }
    }
    static final class Fixture {
        final FakeFiles files = new FakeFiles(); final Config config = new Config(); String build = BUILD, boot = BOOT;
        String run(String op) {
            String json = CheckpointBridgeTest.run(request(op), 0,
                    () -> new CheckpointBackend(new CheckpointStorage(files), config, build, boot));
            check(files.handles == 0, "handles released"); return json;
        }
    }
    static final class Config implements CheckpointBackend.Configuration {
        byte[] bytes = PRIVATE.clone(); int reads, validations; boolean race, invalid;
        public byte[] read() { reads++; return race && reads > 1 ? new byte[]{1} : bytes.clone(); }
        public void validate(byte[] bytes) throws Exception { validations++; if (invalid) throw CheckpointRecord.invalid(); }
    }
    static final class Node {
        boolean directory, regular; int uid, gid, mode; final long inode; byte[] bytes = new byte[0];
        Node(boolean dir, int uid, int gid, int mode, long inode) {
            directory = dir; regular = !dir; this.uid = uid; this.gid = gid; this.mode = mode; this.inode = inode;
        }
    }
    static final class FakeFiles implements CheckpointStorage.FileSystem {
        final Map<String, Node> nodes = new HashMap<>(); long next = 1; int handles;
        boolean locked, conflict, swap, shortRead, tooMany; String failure;
        FakeFiles() {
            nodes.put("/", node(true, 0, 0, 0755)); nodes.put("/data", node(true, 1000, 1000, 0771));
            nodes.put("/data/adb", node(true, 0, 0, 0700));
        }
        Node node(boolean dir, int uid, int gid, int mode) { return new Node(dir, uid, gid, mode, next++); }
        void directory() { nodes.put(CheckpointStorage.DIRECTORY, node(true, 0, 0, 0700)); }
        int pending() { return (int) nodes.keySet().stream().filter(k -> k.endsWith(".pending")).count(); }
        CheckpointStorage.Metadata stat(Node n) {
            if (n == null) return null;
            long links = nodes.values().stream().filter(v -> v == n).count();
            return new CheckpointStorage.Metadata(n.directory, n.regular, n.uid, n.gid, n.mode, n.directory ? 2 : links, n.bytes.length, 1, n.inode);
        }
        public CheckpointStorage.Metadata metadata(String path) { return stat(nodes.get(path)); }
        public boolean makePrivateDirectory(String path) {
            if (nodes.containsKey(path)) return false; nodes.put(path, node(true, 0, 0, 0700)); return true;
        }
        public CheckpointStorage.Handle open(String path, CheckpointStorage.OpenMode mode) throws Exception {
            Node found = nodes.get(path);
            if (mode == CheckpointStorage.OpenMode.EXCLUSIVE) {
                if (found != null) throw new CheckpointStorage.Exists();
                found = node(false, 0, 0, 0600); nodes.put(path, found);
            }
            if (found == null) throw new IOException("PRIVATE missing");
            if (swap && path.equals(CheckpointStorage.CHECKPOINT)) {
                swap = false; Node replacement = node(false, 0, 0, 0600); replacement.bytes = found.bytes.clone();
                found = replacement; nodes.put(path, found);
            }
            final Node n = found; handles++;
            return new CheckpointStorage.Handle() {
                boolean closed;
                public CheckpointStorage.Metadata metadata() { return stat(n); }
                public byte[] readBounded(int max) throws Exception {
                    if (n.bytes.length > max) throw CheckpointRecord.invalid();
                    return shortRead ? Arrays.copyOf(n.bytes, n.bytes.length - 1) : n.bytes.clone();
                }
                public void writeAll(byte[] bytes) throws Exception { fault("write"); n.bytes = bytes.clone(); }
                public void sync() throws Exception { fault("file_sync"); }
                public CheckpointStorage.Lock tryLock() {
                    if (locked) return null; locked = true; return () -> locked = false;
                }
                public void close() { if (!closed) handles--; closed = true; }
            };
        }
        public void linkNew(String from, String to) throws Exception {
            fault("link");
            if (conflict) { Node n = node(false, 0, 0, 0600); n.bytes = new byte[]{99}; nodes.put(to, n); }
            if (nodes.containsKey(to)) throw new CheckpointStorage.Exists();
            nodes.put(to, nodes.get(from));
        }
        public void unlink(String path) throws Exception { if (nodes.remove(path) == null) throw new IOException("PRIVATE missing"); }
        public void syncDirectory(String path) throws Exception { fault("dir_sync"); }
        public List<String> entryNames(String path) throws Exception {
            if (tooMany) throw new CheckpointBridge.Failure(CheckpointBridge.Status.UNSAFE_STORAGE);
            List<String> names = new ArrayList<>();
            for (String key : nodes.keySet()) if (key.startsWith(path + "/")) names.add(key.substring(path.length() + 1));
            return names;
        }
        void fault(String point) throws IOException { if (point.equals(failure)) throw new IOException("PRIVATE failure"); }
    }
    static void rejectRecord(byte[] bytes) throws Exception {
        try { CheckpointRecord.decode(bytes); throw new AssertionError("invalid accepted"); }
        catch (CheckpointBridge.Failure expected) { check(expected.status == CheckpointBridge.Status.INVALID_CHECKPOINT, "invalid record"); }
    }
    static void rehash(byte[] bytes) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(bytes, bytes.length - 32));
        System.arraycopy(digest, 0, bytes, bytes.length - 32, 32);
    }
    static void check(boolean value, String message) { assertions++; if (!value) throw new AssertionError(message); }
}
