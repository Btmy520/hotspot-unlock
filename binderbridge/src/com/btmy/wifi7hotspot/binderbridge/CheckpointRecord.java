package com.btmy.wifi7hotspot.binderbridge;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Arrays;

/** Versioned, bounded, self-checking private file. No contents are report fields. */
public final class CheckpointRecord {
    static final int MAX_PARCEL_BYTES = 65536;
    static final int MAX_FILE_BYTES = MAX_PARCEL_BYTES + 2200;
    private static final byte[] MAGIC = "HUCP0001".getBytes(StandardCharsets.US_ASCII);
    private final String build;
    private final String boot;
    private final byte[] parcel;

    public CheckpointRecord(String build, String boot, byte[] parcel) throws CheckpointBridge.Failure {
        if (!validBuild(build) || !validBoot(boot) || parcel == null
                || parcel.length == 0 || parcel.length > MAX_PARCEL_BYTES) throw invalid();
        this.build = build;
        this.boot = boot;
        this.parcel = parcel.clone();
    }

    public byte[] parcel() { return parcel.clone(); }
    public int parcelBytes() { return parcel.length; }
    public boolean compatible(String currentBuild, String currentBoot) {
        return build.equals(currentBuild) && boot.equals(currentBoot);
    }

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
