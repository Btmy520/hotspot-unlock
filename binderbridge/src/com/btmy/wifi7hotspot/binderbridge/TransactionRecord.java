package com.btmy.wifi7hotspot.binderbridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/** Complete private transaction state; format validation is separate from permission to restore. */
public final class TransactionRecord {
    public static final int MAX_FILE_BYTES = 135000;
    private static final byte[] MAGIC = "HUTX0001".getBytes(StandardCharsets.US_ASCII);
    private final String build;
    private final String boot;
    private final String id;
    private final TransactionBridge.Phase phase;
    private final long revision;
    private final boolean idleBefore;
    private final boolean idleCandidate;
    private final byte[] original;
    private final byte[] candidate;

    public TransactionRecord(String build, String boot, String id, TransactionBridge.Phase phase,
            long revision, boolean idleBefore, boolean idleCandidate, byte[] original, byte[] candidate)
            throws TransactionBridge.Failure {
        if (!CheckpointRecord.validBuild(build) || !CheckpointRecord.validBoot(boot) || !validId(id)
                || phase == null || revision < 1 || !validParcel(original) || !validParcel(candidate)) throw invalid();
        boolean same = Arrays.equals(original, candidate);
        if ((idleBefore == idleCandidate) != same
                || (phase == TransactionBridge.Phase.UNCHANGED && !same)
                || (phase != TransactionBridge.Phase.UNCHANGED && phase != TransactionBridge.Phase.PREPARED && same)) throw invalid();
        this.build = build;
        this.boot = boot;
        this.id = id;
        this.phase = phase;
        this.revision = revision;
        this.idleBefore = idleBefore;
        this.idleCandidate = idleCandidate;
        this.original = original.clone();
        this.candidate = candidate.clone();
    }
    public String id() { return id; }
    public TransactionBridge.Phase phase() { return phase; }
    public long revision() { return revision; }
    public boolean idleBefore() { return idleBefore; }
    public boolean idleCandidate() { return idleCandidate; }
    public byte[] original() { return original.clone(); }
    public byte[] candidate() { return candidate.clone(); }
    public boolean compatible(String currentBuild, String currentBoot) { return build.equals(currentBuild) && boot.equals(currentBoot); }
    public TransactionRecord withPhase(TransactionBridge.Phase next) throws TransactionBridge.Failure {
        if (revision == Long.MAX_VALUE) throw invalid();
        return new TransactionRecord(build, boot, id, next, revision + 1, idleBefore, idleCandidate, original, candidate);
    }
    public static boolean validId(String value) { return CheckpointRecord.validBoot(value); }

    public byte[] encode() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.write(MAGIC);
        byte[] fingerprint = build.getBytes(StandardCharsets.US_ASCII);
        out.writeShort(fingerprint.length);
        out.write(fingerprint);
        out.write(boot.getBytes(StandardCharsets.US_ASCII));
        out.write(id.getBytes(StandardCharsets.US_ASCII));
        out.writeByte(phase.code);
        out.writeLong(revision);
        out.writeByte(idleBefore ? 1 : 0);
        out.writeByte(idleCandidate ? 1 : 0);
        out.writeInt(original.length);
        out.write(original);
        out.writeInt(candidate.length);
        out.write(candidate);
        out.flush();
        out.write(digest(bytes.toByteArray()));
        out.flush();
        return bytes.toByteArray();
    }
    public static TransactionRecord decode(byte[] file) throws Exception {
        if (file == null || file.length < 8 + 2 + 1 + 36 + 36 + 1 + 8 + 2 + 4 + 1 + 4 + 1 + 32
                || file.length > MAX_FILE_BYTES) throw invalid();
        byte[] body = Arrays.copyOf(file, file.length - 32);
        if (!MessageDigest.isEqual(digest(body), Arrays.copyOfRange(file, body.length, file.length))) throw invalid();
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            byte[] magic = new byte[MAGIC.length]; in.readFully(magic);
            if (!Arrays.equals(magic, MAGIC)) throw invalid();
            int length = in.readUnsignedShort();
            if (length < 1 || length > 2048 || length > in.available()) throw invalid();
            byte[] fingerprint = new byte[length]; in.readFully(fingerprint);
            byte[] boot = new byte[36]; in.readFully(boot);
            byte[] id = new byte[36]; in.readFully(id);
            TransactionBridge.Phase phase = TransactionBridge.Phase.fromCode(in.readUnsignedByte());
            long revision = in.readLong();
            int before = in.readUnsignedByte(), target = in.readUnsignedByte();
            if (before > 1 || target > 1) throw invalid();
            byte[] original = readParcel(in), candidate = readParcel(in);
            if (in.available() != 0) throw invalid();
            return new TransactionRecord(new String(fingerprint, StandardCharsets.US_ASCII),
                    new String(boot, StandardCharsets.US_ASCII), new String(id, StandardCharsets.US_ASCII),
                    phase, revision, before == 1, target == 1, original, candidate);
        } catch (IOException malformed) { throw invalid(); }
    }
    private static byte[] readParcel(DataInputStream in) throws Exception {
        int length = in.readInt();
        if (length < 1 || length > CheckpointRecord.MAX_PARCEL_BYTES || length > in.available()) throw invalid();
        byte[] bytes = new byte[length]; in.readFully(bytes); return bytes;
    }
    private static boolean validParcel(byte[] bytes) {
        return bytes != null && bytes.length >= 1 && bytes.length <= CheckpointRecord.MAX_PARCEL_BYTES;
    }
    private static byte[] digest(byte[] bytes) throws Exception { return MessageDigest.getInstance("SHA-256").digest(bytes); }
    static TransactionBridge.Failure invalid() { return new TransactionBridge.Failure(TransactionBridge.Status.INVALID_JOURNAL); }
}
