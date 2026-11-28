package com.btmy.wifi7hotspot.binderbridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/**
 * Complete private transaction journal record; structural validation is separate from restore eligibility.
 * 中文：完整的私有事务日志记录，负责 {@code HUTX0001} 编解码与自校验，与恢复权限判断严格解耦。
 */
public final class TransactionRecord {
    /** Maximum serialized journal file size in bytes. 中文：事务日志文件允许的最大字节数上限。 */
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

    /**
     * Constructs a validated transaction journal record checking build/boot IDs, phase invariants, and parcels.
     * 中文：校验构建指纹、启动 ID、事务 ID、阶段不变量及原始/候选 Parcel 后构造事务记录。
     */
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
    /** Returns the lowercase UUID identifying this transaction. 中文：返回标识该事务的小写 UUID。 */
    public String id() { return id; }
    /** Returns the persisted state-machine phase. 中文：返回已持久化的事务状态机阶段。 */
    public TransactionBridge.Phase phase() { return phase; }
    /** Returns the monotonically increasing journal revision number. 中文：返回单调递增的日志修订版本号。 */
    public long revision() { return revision; }
    /** Returns the auto-shutdown state captured in the original snapshot. 中文：返回原始快照中的自动关闭状态。 */
    public boolean idleBefore() { return idleBefore; }
    /** Returns the target auto-shutdown state in the candidate snapshot. 中文：返回候选快照中的目标自动关闭状态。 */
    public boolean idleCandidate() { return idleCandidate; }
    /** Returns a defensive copy of the original configuration parcel. 中文：返回原始配置 Parcel 的防御性拷贝。 */
    public byte[] original() { return original.clone(); }
    /** Returns a defensive copy of the candidate configuration parcel. 中文：返回候选配置 Parcel 的防御性拷贝。 */
    public byte[] candidate() { return candidate.clone(); }
    /**
     * Checks whether this record matches the active OS build fingerprint and kernel boot UUID.
     * 中文：检查该事务记录是否与当前系统构建指纹及内核启动 UUID 匹配。
     */
    public boolean compatible(String currentBuild, String currentBoot) { return build.equals(currentBuild) && boot.equals(currentBoot); }
    /**
     * Returns a new record transitioned to {@code next} with {@code revision} incremented by one.
     * 中文：返回切换至下一阶段 {@code next} 且修订号加一的新事务记录。
     */
    public TransactionRecord withPhase(TransactionBridge.Phase next) throws TransactionBridge.Failure {
        if (revision == Long.MAX_VALUE) throw invalid();
        return new TransactionRecord(build, boot, id, next, revision + 1, idleBefore, idleCandidate, original, candidate);
    }
    /**
     * Validates that {@code value} is a canonical 36-character lowercase hexadecimal UUID string.
     * 中文：校验 {@code value} 是否为标准 36 位小写十六进制 UUID 字符串。
     */
    public static boolean validId(String value) { return CheckpointRecord.validBoot(value); }

    /**
     * Serializes this transaction record into the {@code HUTX0001} binary format with trailing SHA-256 digest.
     * 中文：将事务记录编码为带尾部 SHA-256 摘要的 {@code HUTX0001} 二进制格式。
     */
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
    /**
     * Verifies size limits, SHA-256 digest, magic header, and field invariants to decode a transaction record.
     * 中文：按长度限制、SHA-256 摘要、魔数与字段不变量严格校验并解码事务日志记录。
     */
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
