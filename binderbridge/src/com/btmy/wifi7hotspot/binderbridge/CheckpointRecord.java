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
 * Versioned, size-bounded, SHA-256 self-checking private checkpoint record; raw contents never leave storage.
 * 中文：带版本头、长度上限与 SHA-256 自校验的私有检查点记录，原始内容绝不进入上报字段。
 */
public final class CheckpointRecord {
    static final int MAX_PARCEL_BYTES = 65536;
    static final int MAX_FILE_BYTES = MAX_PARCEL_BYTES + 2200;
    private static final byte[] MAGIC = "HUCP0001".getBytes(StandardCharsets.US_ASCII);
    private final String build;
    private final String boot;
    private final byte[] parcel;

    /**
     * Constructs a validated checkpoint record bound to a build fingerprint, boot UUID, and Parcel payload.
     * 中文：构造绑定构建指纹、启动 UUID 与 Parcel 字节的已校验检查点记录。
     */
    public CheckpointRecord(String build, String boot, byte[] parcel) throws CheckpointBridge.Failure {
        if (!validBuild(build) || !validBoot(boot) || parcel == null
                || parcel.length == 0 || parcel.length > MAX_PARCEL_BYTES) throw invalid();
        this.build = build;
        this.boot = boot;
        this.parcel = parcel.clone();
    }

    /** Returns a defensive copy of the marshalled parcel bytes. 中文：返回配置 Parcel 字节的防御性拷贝。 */
    public byte[] parcel() { return parcel.clone(); }
    /** Returns the length of the marshalled configuration parcel in bytes. 中文：返回配置 Parcel 的字节长度。 */
    public int parcelBytes() { return parcel.length; }
    /**
     * Checks whether this checkpoint matches the active OS build fingerprint and kernel boot UUID.
     * 中文：判断该检查点是否与当前系统构建指纹及内核启动 UUID 兼容。
     */
    public boolean compatible(String currentBuild, String currentBoot) {
        return build.equals(currentBuild) && boot.equals(currentBoot);
    }

    /**
     * Serializes this record into the {@code HUCP0001} binary format with a trailing SHA-256 digest.
     * 中文：将检查点记录编码为带尾部 SHA-256 摘要的 {@code HUCP0001} 二进制格式。
     */
    public byte[] encode() throws Exception {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        DataOutputStream out = new DataOutputStream(bytes);
        out.write(MAGIC);
        byte[] fingerprint = build.getBytes(StandardCharsets.US_ASCII);
        out.writeShort(fingerprint.length);
        out.write(fingerprint);
        out.write(boot.getBytes(StandardCharsets.US_ASCII));
        out.writeInt(parcel.length);
        out.write(parcel);
        out.flush();
        byte[] body = bytes.toByteArray();
        out.write(digest(body));
        out.flush();
        return bytes.toByteArray();
    }

    /**
     * Verifies size bounds, SHA-256 digest, magic header, and field layout to decode a checkpoint record.
     * 中文：按长度上限、SHA-256 摘要、魔数与字段边界严格校验并解码检查点记录。
     */
    public static CheckpointRecord decode(byte[] file) throws Exception {
        if (file == null || file.length < MAGIC.length + 2 + 1 + 36 + 4 + 1 + 32
                || file.length > MAX_FILE_BYTES) throw invalid();
        byte[] body = Arrays.copyOf(file, file.length - 32);
        if (!MessageDigest.isEqual(digest(body), Arrays.copyOfRange(file, body.length, file.length))) throw invalid();
        try {
            DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
            byte[] magic = new byte[MAGIC.length];
            in.readFully(magic);
            if (!Arrays.equals(MAGIC, magic)) throw invalid();
            int buildLength = in.readUnsignedShort();
            if (buildLength < 1 || buildLength > 2048 || in.available() < buildLength + 40) throw invalid();
            byte[] build = new byte[buildLength];
            in.readFully(build);
            byte[] boot = new byte[36];
            in.readFully(boot);
            int parcelLength = in.readInt();
            if (parcelLength < 1 || parcelLength > MAX_PARCEL_BYTES || parcelLength != in.available()) throw invalid();
            byte[] parcel = new byte[parcelLength];
            in.readFully(parcel);
            return new CheckpointRecord(new String(build, StandardCharsets.US_ASCII),
                    new String(boot, StandardCharsets.US_ASCII), parcel);
        } catch (IOException malformed) {
            throw invalid();
        }
    }

    static boolean validBuild(String value) {
        if (value == null || value.isEmpty() || value.length() > 2048) return false;
        for (int i = 0; i < value.length(); i++) if (value.charAt(i) < 33 || value.charAt(i) > 126) return false;
        return true;
    }

    static boolean validBoot(String value) {
        if (value == null || value.length() != 36) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (i == 8 || i == 13 || i == 18 || i == 23) {
                if (c != '-') return false;
            } else if (!(c >= '0' && c <= '9') && !(c >= 'a' && c <= 'f')) return false;
        }
        return true;
    }

    private static byte[] digest(byte[] bytes) throws Exception {
        return MessageDigest.getInstance("SHA-256").digest(bytes);
    }

    static CheckpointBridge.Failure invalid() {
        return new CheckpointBridge.Failure(CheckpointBridge.Status.INVALID_CHECKPOINT);
    }
}
