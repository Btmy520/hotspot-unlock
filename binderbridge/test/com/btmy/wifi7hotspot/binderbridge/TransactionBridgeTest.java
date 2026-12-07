package com.btmy.wifi7hotspot.binderbridge;

import java.io.IOException;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** Actual state machine tests, including uncertain Binder dispatch and durable-journal faults. */
public final class TransactionBridgeTest {
    static final String BUILD = "PRIVATE_BUILD/device:16/test:user/keys";
    static final String BOOT = "00112233-4455-6677-8899-aabbccddeeff";
    static final String ID = "10112233-4455-6677-8899-aabbccddeeff";
    static final String OTHER_ID = "20112233-4455-6677-8899-aabbccddeeff";
    static final byte[] ORIGINAL = {0, 42, 17};
    static final byte[] CANDIDATE = {1, 42, 17};
    static final byte[] OTHER = {1, 99, 17};
    static int assertions;

    public static void main(String[] args) throws Exception {
        requestGates();
        keepLifecycle();
        changedLifecycle();
        conflictAndOwnership();
        dispatchFailures();
        persistenceFailures();
        recordValidation();
        System.err.println("PASS: " + assertions + " transaction engine assertions");
    }
    static Map<String, Object> request(String operation, Object mode, Object id) {
        Map<String, Object> result = new HashMap<>();
        result.put("op", "config_transaction");
        result.put("operation", operation);
        if (mode != null) result.put("auto_shutdown", mode);
        if (id != null) result.put("transaction_id", id);
        return result;
    }
    static String execute(Map<String, ?> request, int uid, TransactionBridge.Factory factory) {
        String json = TransactionBridge.execute(request, uid, factory).toJson();
        check(!json.contains("PRIVATE") && !json.contains(BUILD) && !json.contains(BOOT), "private data not projected");
        System.out.println(json);
        return json;
    }
    static void expect(String json, String status) {
        check(json.contains("\"status\":\"" + status + "\""), status + ": " + json);
    }
    static void field(String json, String key, Object value) {
        String wire = value instanceof String ? "\"" + value + "\"" : String.valueOf(value);
        check(json.contains("\"" + key + "\":" + wire), key + " expected " + wire);
    }
    static void requestGates() {
        final int[] factories = {0};
        TransactionBridge.Factory forbidden = () -> { factories[0]++; return null; };
        for (String operation : new String[]{"prepare", "status", "apply", "restore", "discard"}) {
            Map<String, Object> valid = request(operation, operation.equals("prepare") ? "keep" : null,
                    operation.equals("apply") || operation.equals("restore") || operation.equals("discard") ? ID : null);
            for (int uid : new int[]{1, 1000, 2000, Integer.MAX_VALUE}) {
                String json = execute(valid, uid, forbidden); expect(json, "root_required"); field(json, "write_attempted", false);
            }
            Map<String, Object> extra = new HashMap<>(valid); extra.put("path", "PRIVATE");
            expect(execute(extra, 0, forbidden), "invalid_request");
        }
        for (Object mode : new Object[]{"KEEP", " keep", "disabled ", 1, true}) {
            expect(execute(request("prepare", mode, null), 0, forbidden), "invalid_request");
        }
        expect(execute(request("prepare", null, null), 0, forbidden), "invalid_request");
        for (Object id : new Object[]{"", ID.toUpperCase(), ID + " ", "../PRIVATE", 1, true}) {
            expect(execute(request("apply", null, id), 0, forbidden), "invalid_request");
        }
        expect(execute(request("apply", null, null), 0, forbidden), "invalid_request");
        expect(execute(request("status", "keep", null), 0, forbidden), "invalid_request");
        expect(execute(request("status", null, ID), 0, forbidden), "invalid_request");
        expect(execute(null, 0, forbidden), "invalid_request");
        check(factories[0] == 0, "all malformed/nonroot operations gated before factory");
        expect(execute(request("status", null, null), 0, forbidden), "unavailable");
        expect(execute(request("status", null, null), 0, () -> { throw new IOException("PRIVATE"); }), "io_error");
        expect(execute(request("status", null, null), 0,
                () -> { throw new TransactionBridge.Failure(TransactionBridge.Status.BUSY); }), "busy");
    }
    static void keepLifecycle() throws Exception {
        Fixture f = new Fixture();
        expect(f.run("status"), "absent");
        for (String op : new String[]{"apply", "restore", "discard"}) expect(f.runWithId(op, ID), "id_mismatch");
        String prepared = f.prepare("keep");
        expect(prepared, "prepared"); field(prepared, "configuration_relation", "both");
        expect(f.run("restore"), "invalid_phase");
        expect(f.prepare("enabled"), "already_exists");
        String status = f.run("status"); expect(status, "observed"); field(status, "phase", "prepared");
        String applied = f.run("apply"); expect(applied, "no_change"); field(applied, "phase", "unchanged");
        field(applied, "configuration_relation", "both"); field(applied, "write_attempted", false);
        expect(f.run("apply"), "invalid_phase");
        expect(f.run("restore"), "no_change");
        String discarded = f.run("discard"); expect(discarded, "discarded"); field(discarded, "phase", "unchanged");
        field(discarded, "configuration_relation", "both");
        expect(f.run("status"), "absent");
        check(f.config.writes == 0 && f.config.writePreparations == 0, "keep lifecycle never prepares or invokes setter");
        check(f.store.record == null && f.store.closes == f.store.acquires, "keep journal gone and locks released");
        f = new Fixture(); expect(f.prepare("disabled"), "prepared"); expect(f.run("apply"), "no_change");
        check(f.config.writes == 0, "explicit already-equal target is also no-op");
    }
    static void changedLifecycle() throws Exception {
        Fixture f = new Fixture(); expect(f.prepare("enabled"), "prepared");
        expect(f.runWithId("apply", OTHER_ID), "id_mismatch");
        String applied = f.run("apply");
        expect(applied, "applied"); field(applied, "phase", "applied"); field(applied, "write_attempted", true);
        field(applied, "configuration_relation", "candidate");
        check(f.config.writes == 1 && f.store.decoded().revision() == 3, "intent and accepted revision durable");
        expect(f.run("apply"), "invalid_phase");
        expect(f.run("discard"), "conflict");
        String observed = f.run("status"); expect(observed, "observed"); field(observed, "write_attempted", false);
        String restored = f.run("restore"); expect(restored, "restored"); field(restored, "phase", "restored");
        field(restored, "write_attempted", true); field(restored, "configuration_relation", "original");
        check(f.config.writes == 2 && f.store.decoded().revision() == 5, "exactly one restore setter");
        String repeat = f.run("restore"); expect(repeat, "already_original"); field(repeat, "write_attempted", false);
        check(f.config.writes == 2, "repeat restoration is observation only");
        expect(f.run("discard"), "discarded"); expect(f.run("status"), "absent");
        check(f.events.contains("apply_intent:write") && f.events.contains("restore_intent:write"), "every setter has durable proper intent");
    }
    static void conflictAndOwnership() throws Exception {
        Fixture f = new Fixture(); f.prepare("enabled"); f.config.current = OTHER.clone();
        expect(f.run("apply"), "conflict"); check(f.store.decoded().phase() == TransactionBridge.Phase.PREPARED, "pre-intent conflict preserves phase");
        expect(f.run("discard"), "conflict"); check(f.store.record != null && f.config.writes == 0, "conflict retains material");
        f = new Fixture(); f.prepare("enabled");
        final Fixture changed = f; f.store.afterReplace = () -> changed.config.current = OTHER.clone();
        String raced = f.run("apply"); expect(raced, "conflict"); field(raced, "phase", "apply_intent");
        check(f.config.writes == 0, "second comparison blocks setter");
        for (TransactionBridge.Phase phase : new TransactionBridge.Phase[]{
                TransactionBridge.Phase.APPLY_INTENT, TransactionBridge.Phase.RESTORE_INTENT, TransactionBridge.Phase.RESTORED}) {
            f = new Fixture(); f.load(phase); f.config.current = CANDIDATE.clone();
            String result = f.run("restore"); expect(result, "unconfirmed"); field(result, "write_attempted", false);
            check(f.config.writes == 0 && f.store.decoded().phase() == phase, "intent/terminal candidate never grants ownership");
            expect(f.run("discard"), "conflict");
            String observed = f.run("status"); expect(observed, "observed"); field(observed, "phase", phase.key);
            check(f.store.decoded().phase() == phase, "status never upgrades phase");
        }
        for (TransactionBridge.Phase phase : new TransactionBridge.Phase[]{
                TransactionBridge.Phase.APPLY_INTENT, TransactionBridge.Phase.APPLIED,
                TransactionBridge.Phase.RESTORE_INTENT, TransactionBridge.Phase.RESTORED}) {
            f = new Fixture(); f.load(phase);
            String result = f.run("restore"); expect(result, "already_original"); field(result, "phase", "restored");
            check(f.config.writes == 0, "original matching recovery has zero setter");
        }
        f = new Fixture(); f.load(TransactionBridge.Phase.APPLIED); f.config.current = CANDIDATE.clone();
        final Fixture restoreRace = f; f.store.afterReplace = () -> restoreRace.config.current = OTHER.clone();
        expect(f.run("restore"), "conflict"); check(f.config.writes == 0, "restore rechecks after intent");
        f = new Fixture(); f.prepare("enabled"); f.boot = OTHER_ID;
        for (String op : new String[]{"status", "apply", "restore", "discard"}) expect(f.run(op), "incompatible_transaction");
        check(f.store.record != null && f.config.writes == 0, "incompatible journal preserved");
        f = new Fixture(); f.prepare("enabled"); f.config.failReadAt = f.config.reads + 1;
        String unavailable = f.run("status"); expect(unavailable, "unavailable"); field(unavailable, "configuration_relation", "unknown");
        f = new Fixture(); f.prepare("keep"); f.run("apply"); f.config.current = OTHER.clone();
        String changedKeep = f.run("status"); expect(changedKeep, "observed"); field(changedKeep, "phase", "unchanged");
        field(changedKeep, "configuration_relation", "other");
        expect(f.run("restore"), "conflict"); expect(f.run("discard"), "conflict");
        check(f.config.writes == 0 && f.store.record != null, "externally changed no-op transaction retained");
    }
    static void dispatchFailures() throws Exception {
        Fixture f = new Fixture(); f.prepare("enabled"); f.config.accepted = false; f.config.changeOnWrite = false;
        String rejected = f.run("apply"); expect(rejected, "write_rejected"); field(rejected, "phase", "apply_intent");
        field(rejected, "configuration_relation", "original"); field(rejected, "write_attempted", true);
        expect(f.run("restore"), "already_original"); check(f.config.writes == 1, "rejected write not retried");
        f = new Fixture(); f.prepare("enabled"); f.config.throwOnWrite = true;
        String ambiguous = f.run("apply"); expect(ambiguous, "unconfirmed"); field(ambiguous, "configuration_relation", "candidate");
        expect(f.run("restore"), "unconfirmed"); check(f.config.writes == 1, "exception after effect never grants restoration ownership");
        f = new Fixture(); f.prepare("enabled"); f.config.changeOnWrite = false;
        expect(f.run("apply"), "unconfirmed"); check(f.config.writes == 1, "accepted response without matching readback not verified");
        f = new Fixture(); f.prepare("enabled"); f.config.failReadAfterWrite = true;
        String unread = f.run("apply"); expect(unread, "unconfirmed"); field(unread, "configuration_relation", "unknown");
        check(f.store.decoded().phase() == TransactionBridge.Phase.APPLY_INTENT, "unknown readback preserves intent");
        f = new Fixture(); f.load(TransactionBridge.Phase.APPLIED); f.config.current = CANDIDATE.clone();
        f.config.accepted = false; f.config.changeOnWrite = false;
        String refusedRestore = f.run("restore"); expect(refusedRestore, "write_rejected");
        field(refusedRestore, "phase", "restore_intent"); field(refusedRestore, "configuration_relation", "candidate");
        expect(f.run("restore"), "unconfirmed"); check(f.config.writes == 1, "ambiguous restore not retried");
        f = new Fixture(); f.prepare("enabled"); f.config.accepted = "PRIVATE_invalid_boolean";
        expect(f.run("apply"), "unconfirmed");
    }
    static void persistenceFailures() throws Exception {
        Fixture f = new Fixture(); f.store.failPublish = true; expect(f.prepare("enabled"), "io_error");
        check(f.config.writes == 0 && f.store.record == null, "prepare publication failure has zero write");
        f = new Fixture(); f.prepare("enabled"); f.store.failReplaceAt = 1;
        String intentFailure = f.run("apply"); expect(intentFailure, "io_error"); field(intentFailure, "write_attempted", false);
        check(f.config.writes == 0, "failed durable intent prevents setter");
        f = new Fixture(); f.prepare("enabled"); f.store.failReplaceAt = 2;
        String completionFailure = f.run("apply"); expect(completionFailure, "io_error");
        field(completionFailure, "write_attempted", true); field(completionFailure, "transaction_id", null);
        check(f.config.writes == 1 && f.store.decoded().phase() == TransactionBridge.Phase.APPLY_INTENT, "completion failure keeps uncertain intent");
        expect(f.run("restore"), "unconfirmed"); check(f.config.writes == 1, "lost completion cannot authorize restore");
        f = new Fixture(); f.prepare("enabled"); f.store.failReplaceAt = 1; f.store.failAfterReplace = true;
        expect(f.run("apply"), "io_error"); check(f.config.writes == 0, "intent directory fsync failure still prevents setter");
        expect(f.run("apply"), "invalid_phase");
        f = new Fixture(); f.prepare("enabled"); f.config.failPreparation = true;
        expect(f.run("apply"), "unavailable"); check(f.store.decoded().phase() == TransactionBridge.Phase.PREPARED, "API resolved before intent");
        f = new Fixture(); f.prepare("enabled"); f.store.failClose = true;
        String close = f.run("apply"); expect(close, "io_error"); field(close, "write_attempted", true);
        f = new Fixture(); f.prepare("enabled"); f.store.failReplaceAt = 2; f.store.failAfterReplace = true;
        String renamed = f.run("apply"); expect(renamed, "io_error"); field(renamed, "write_attempted", true);
        field(renamed, "transaction_id", null);
        check(f.store.decoded().phase() == TransactionBridge.Phase.APPLIED && f.config.writes == 1,
                "post-rename failure leaves durable phase discoverable, never guessed in error");
        String rediscovered = f.run("status"); expect(rediscovered, "observed"); field(rediscovered, "phase", "applied");
        expect(f.run("restore"), "restored"); check(f.config.writes == 2, "explicit restore after observed APPLIED");
        for (TransactionBridge.Status failure : new TransactionBridge.Status[]{
                TransactionBridge.Status.CONFLICT, TransactionBridge.Status.UNSAFE_STORAGE, TransactionBridge.Status.INVALID_JOURNAL}) {
            f = new Fixture(); f.prepare("enabled"); f.store.failReplaceAt = 2; f.store.replaceFailure = failure;
            String result = f.run("apply"); expect(result, failure.key); field(result, "write_attempted", true);
            field(result, "transaction_id", null);
            check(f.config.writes == 1, "postsetter storage failure preserves attempt fact");
        }
    }
    static void recordValidation() throws Exception {
        TransactionRecord record = new TransactionRecord(BUILD, BOOT, ID, TransactionBridge.Phase.PREPARED, 1,
                false, true, ORIGINAL, CANDIDATE);
        byte[] encoded = record.encode();
        TransactionRecord decoded = TransactionRecord.decode(encoded);
        check(Arrays.equals(decoded.original(), ORIGINAL) && Arrays.equals(decoded.candidate(), CANDIDATE), "complete two parcels roundtrip");
        check(decoded.withPhase(TransactionBridge.Phase.APPLY_INTENT).revision() == 2, "revision increments");
        byte[] copy = decoded.original(); copy[0] = 4; check(Arrays.equals(decoded.original(), ORIGINAL), "defensive copies");
        for (byte[] bytes : new byte[][]{null, new byte[0], Arrays.copyOf(encoded, encoded.length - 1),
                Arrays.copyOf(encoded, encoded.length + 1), new byte[TransactionRecord.MAX_FILE_BYTES + 1]}) rejectRecord(bytes);
        byte[] corrupt = encoded.clone(); corrupt[0] ^= 1; rejectRecord(corrupt);
        byte[] unknown = encoded.clone(); unknown[7] = '2'; rehash(unknown); rejectRecord(unknown);
        byte[] badPhase = encoded.clone(); badPhase[10 + BUILD.length() + 72] = 99; rehash(badPhase); rejectRecord(badPhase);
        try { new TransactionRecord(BUILD, BOOT, ID, TransactionBridge.Phase.APPLIED, 1, false, false, ORIGINAL, ORIGINAL); fail("invalid no-op phase"); }
        catch (TransactionBridge.Failure expected) { check(true, "phase/bytes invariant"); }
        try { new TransactionRecord(BUILD, BOOT, ID, TransactionBridge.Phase.PREPARED, 1, false, true, ORIGINAL, ORIGINAL); fail("false candidate flags"); }
        catch (TransactionBridge.Failure expected) { check(true, "flag/bytes invariant"); }
        try { new TransactionRecord(BUILD, BOOT, ID, TransactionBridge.Phase.PREPARED, Long.MAX_VALUE, false, true, ORIGINAL, CANDIDATE)
                .withPhase(TransactionBridge.Phase.APPLY_INTENT); fail("revision overflow"); }
        catch (TransactionBridge.Failure expected) { check(true, "overflow rejected"); }
        Fixture f = new Fixture(); f.store.record = unknown;
        for (String op : new String[]{"status", "apply", "restore", "discard"}) expect(f.runWithId(op, ID), "invalid_journal");
        check(f.store.record != null && f.config.writes == 0, "foreign journal retained");
    }

    static final class Fixture {
        final List<String> events = new ArrayList<>();
        final MemoryStore store = new MemoryStore();
        final Config config = new Config(this);
        String build = BUILD, boot = BOOT, id;
        String prepare(String target) {
            String result = execute(request("prepare", target, null), 0, this::backend);
            try { if (store.record != null) id = store.decoded().id(); } catch (Exception ignored) {}
            return result;
        }
        TransactionBackend backend() throws Exception { return new TransactionBackend(store, config, build, boot); }
        String run(String operation) { return runWithId(operation, id == null ? ID : id); }
        String runWithId(String operation, String expected) {
            return execute(request(operation, null, operation.equals("status") ? null : expected), 0, this::backend);
        }
        void load(TransactionBridge.Phase phase) throws Exception {
            store.record = new TransactionRecord(build, boot, ID, phase, 3, false, true, ORIGINAL, CANDIDATE).encode(); id = ID;
        }
    }
    static final class MemoryStore implements TransactionBackend.Store {
        byte[] record;
        int replaces, failReplaceAt, acquires, closes;
        boolean failPublish, failAfterReplace, failClose;
        TransactionBridge.Status replaceFailure;
        Runnable afterReplace;
        TransactionRecord decoded() throws Exception { return TransactionRecord.decode(record); }
        public TransactionBackend.Lease acquire(boolean create) {
            acquires++;
            return new TransactionBackend.Lease() {
                public byte[] read() { return record == null ? null : record.clone(); }
                public void publish(byte[] next) throws Exception {
                    if (failPublish) throw new IOException("PRIVATE fsync");
                    if (record != null) throw new TransactionBridge.Failure(TransactionBridge.Status.ALREADY_EXISTS);
                    record = next.clone();
                }
                public void replace(byte[] expected, byte[] next) throws Exception {
                    check(Arrays.equals(record, expected), "exact previous bytes for journal replace");
                    replaces++;
                    if (failReplaceAt == replaces && !failAfterReplace) {
                        if (replaceFailure != null) throw new TransactionBridge.Failure(replaceFailure);
                        throw new IOException("PRIVATE persistence");
                    }
                    record = next.clone();
                    if (afterReplace != null) afterReplace.run();
                    if (failReplaceAt == replaces) throw new IOException("PRIVATE directory fsync");
                }
                public void discard(byte[] expected) { check(Arrays.equals(record, expected), "guarded discard"); record = null; }
                public void close() throws IOException { closes++; if (failClose) throw new IOException("PRIVATE close"); }
            };
        }
    }
    static final class Config implements TransactionBackend.Configuration {
        final Fixture fixture;
        byte[] current = ORIGINAL.clone();
        int reads, writes, writePreparations, failReadAt;
        boolean throwOnWrite, changeOnWrite = true, failReadAfterWrite, failPreparation;
        Object accepted = true;
        Config(Fixture fixture) { this.fixture = fixture; }
        public TransactionBackend.Snapshot read() throws Exception {
            reads++;
            if (reads == failReadAt || (failReadAfterWrite && writes > 0)) throw new IllegalStateException("PRIVATE read failed");
            return new TransactionBackend.Snapshot(current, current[0] == 1);
        }
        public TransactionBackend.Snapshot prepare(TransactionBackend.Snapshot original, TransactionBridge.AutoShutdown mode) throws Exception {
            byte[] bytes = original.parcel();
            if (mode != TransactionBridge.AutoShutdown.KEEP) bytes[0] = (byte) (mode == TransactionBridge.AutoShutdown.ENABLED ? 1 : 0);
            return new TransactionBackend.Snapshot(bytes, bytes[0] == 1);
        }
        public void validate(TransactionBackend.Snapshot saved) throws Exception {
            if ((saved.parcel()[0] == 1) != saved.enabled()) throw TransactionRecord.invalid();
        }
        public Object prepareWrite(byte[] bytes) throws Exception {
            writePreparations++;
            if (failPreparation) throw new IllegalStateException("PRIVATE setter unavailable");
            return bytes.clone();
        }
        public Object write(Object prepared) throws Exception {
            writes++;
            TransactionBridge.Phase phase = fixture.store.decoded().phase();
            check(phase == TransactionBridge.Phase.APPLY_INTENT || phase == TransactionBridge.Phase.RESTORE_INTENT, "durable intent before every setter");
            fixture.events.add(phase.key + ":write");
            if (changeOnWrite) current = ((byte[]) prepared).clone();
            if (throwOnWrite) throw new IOException("PRIVATE Binder uncertain");
            return accepted;
        }
    }
    static void rejectRecord(byte[] bytes) throws Exception {
        try { TransactionRecord.decode(bytes); fail("invalid record accepted"); }
        catch (TransactionBridge.Failure expected) { check(expected.status == TransactionBridge.Status.INVALID_JOURNAL, "invalid record rejected"); }
    }
    static void rehash(byte[] bytes) throws Exception {
        byte[] hash = MessageDigest.getInstance("SHA-256").digest(Arrays.copyOf(bytes, bytes.length - 32));
        System.arraycopy(hash, 0, bytes, bytes.length - 32, 32);
    }
    static void fail(String message) { throw new AssertionError(message); }
    static void check(boolean value, String message) { assertions++; if (!value) fail(message); }
}
