package com.btmy.wifi7hotspot.validation;

import android.os.Parcel;
import android.os.Parcelable;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.Iterator;
import java.util.concurrent.TimeUnit;
import org.json.JSONArray;
import org.json.JSONObject;

/** External experiment guard. Saved configuration/checkpoint bytes never leave this process. */
public final class NativeSessionGuard {
    private static final String SCRIPT_PATH_PATTERN =
            "/data/local/tmp/hu-mlo-[0-9a-f-]{36}/run.sh";
    private static final String CHECKPOINT_PATH =
            "/data/adb/hotspot-unlock/checkpoint-v1.bin";
    private static final int MAX_CONFIGURATION_BYTES = 65536;
    private static final int MAX_CHECKPOINT_BYTES = 70000;
    private static final int MAX_OUTPUT_BYTES = 32768;
    private static final long SCRIPT_TIMEOUT_SECONDS = 120;
    // Two-interface rollback includes bounded status queries and deletions.
    // Keep the shell's ownership-aware trap alive long enough to finish them.
    private static final long TERMINATION_WAIT_SECONDS = 75;
    private static final long CAPTURE_JOIN_MILLISECONDS = 2000;

    private NativeSessionGuard() {}

    private static void validateInvocation(String[] args) {
        if (android.os.Process.myUid() != 0
                || args.length != 1
                || !args[0].matches(SCRIPT_PATH_PATTERN)) {
            throw new IllegalStateException();
        }
    }

    private static Object wifiService() throws Exception {
        Object binder = Class.forName("android.os.ServiceManager")
                .getMethod("getService", String.class)
                .invoke(null, "wifi");
        return Class.forName("android.net.wifi.IWifiManager$Stub")
                .getMethod("asInterface", Class.forName("android.os.IBinder"))
                .invoke(null, binder);
    }

    private static byte[] readConfiguration(Object service) throws Exception {
        Parcelable configuration = (Parcelable) service.getClass()
                .getMethod("getSoftApConfiguration")
                .invoke(service);
        Parcel parcel = Parcel.obtain();
        try {
            configuration.writeToParcel(parcel, 0);
            if (parcel.hasFileDescriptors()
                    || parcel.dataSize() < 1
                    || parcel.dataSize() > MAX_CONFIGURATION_BYTES) {
                throw new IllegalStateException();
            }
            return parcel.marshall();
        } finally {
            parcel.recycle();
        }
    }

    private static byte[] readCheckpoint() throws Exception {
        File file = new File(CHECKPOINT_PATH);
        if (!file.exists()) {
            return null;
        }
        if (file.length() < 1 || file.length() > MAX_CHECKPOINT_BYTES) {
            throw new IllegalStateException();
        }
        return Files.readAllBytes(file.toPath());
    }

    private static final class PrivateSnapshot {
        private final byte[] configuration;
        private final byte[] checkpoint;

        private PrivateSnapshot(byte[] configuration, byte[] checkpoint) {
            this.configuration = configuration;
            this.checkpoint = checkpoint;
        }

        private static PrivateSnapshot read(Object service) throws Exception {
            return new PrivateSnapshot(readConfiguration(service), readCheckpoint());
        }

        private Comparison compareWithCurrent(Object service) throws Exception {
            // If either read fails, no Comparison is returned and no equality
            // report is emitted. The outer failure response makes no comparison claim.
            boolean configurationSame = Arrays.equals(configuration, readConfiguration(service));
            boolean checkpointSame = Arrays.equals(checkpoint, readCheckpoint());
            return new Comparison(configurationSame, checkpointSame);
        }
    }

    private static final class Comparison {
        private final boolean configurationSame;
        private final boolean checkpointSame;

        private Comparison(boolean configurationSame, boolean checkpointSame) {
            this.configurationSame = configurationSame;
            this.checkpointSame = checkpointSame;
        }
    }

    /** Drains bounded output independently so the child cannot block on its pipe. */
    private static final class Capture implements Runnable {
        private final InputStream stream;
        private byte[] bytes;
        private boolean complete;

        private Capture(InputStream stream) {
            this.stream = stream;
        }

        @Override
        public void run() {
            try (InputStream input = stream) {
                ByteArrayOutputStream output = new ByteArrayOutputStream();
                byte[] block = new byte[1024];
                int count;
                while ((count = input.read(block)) != -1) {
                    if (output.size() + count > MAX_OUTPUT_BYTES) {
                        throw new IllegalStateException();
                    }
                    output.write(block, 0, count);
                }
                bytes = output.toByteArray();
                complete = true;
            } catch (Exception ignored) {
                // An incomplete capture remains a failed result. Never print its raw bytes.
            }
        }
    }

    private static final class ParsedEvents {
        private final JSONArray events;
        private final boolean valid;

        private ParsedEvents(JSONArray events, boolean valid) {
            this.events = events;
            this.valid = valid;
        }
    }

    private static JSONObject parseEvent(String line) throws Exception {
        JSONObject value = new JSONObject(line);
        Iterator<String> keys = value.keys();
        while (keys.hasNext()) {
            if (!Arrays.asList("stage", "ok", "code", "detail").contains(keys.next())) {
                throw new IllegalStateException();
            }
        }
        return value;
    }

    private static ParsedEvents parseEvents(Capture capture) {
        JSONArray events = new JSONArray();
        if (!capture.complete) {
            return new ParsedEvents(events, false);
        }

        boolean valid = true;
        String output = new String(capture.bytes, StandardCharsets.UTF_8);
        for (String line : output.split("\n")) {
            if (line.trim().isEmpty()) {
                continue;
            }
            try {
                // Only the existing event fields are accepted. Native raw logs
                // and unexpected shell diagnostics are never forwarded.
                events.put(parseEvent(line));
            } catch (Exception invalidOutput) {
                // Keep the failure and continue to the private before/after comparison.
                // A non-JSON timeout diagnostic must not erase that final comparison.
                valid = false;
            }
        }
        return new ParsedEvents(events, valid);
    }

    private static final class Report {
        private final boolean scriptCompleted;
        private final int scriptExit;
        private final boolean outputComplete;
        private final ParsedEvents output;
        private final Comparison comparison;

        private Report(boolean scriptCompleted, int scriptExit, boolean outputComplete,
                ParsedEvents output, Comparison comparison) {
            this.scriptCompleted = scriptCompleted;
            this.scriptExit = scriptExit;
            this.outputComplete = outputComplete;
            this.output = output;
            this.comparison = comparison;
        }

        private JSONObject toJson() throws Exception {
            return new JSONObject()
                    .put("script_completed", scriptCompleted)
                    .put("script_exit", scriptExit)
                    .put("saved_configuration_bytes_unchanged", comparison.configurationSame)
                    .put("user_checkpoint_bytes_unchanged", comparison.checkpointSame)
                    .put("output_complete", outputComplete)
                    .put("output_valid", output.valid)
                    .put("events", output.events);
        }

        private boolean successful() {
            return scriptCompleted
                    && scriptExit == 0
                    && output.valid
                    && comparison.configurationSame
                    && comparison.checkpointSame;
        }
    }

    private static Report runTrial(String script, Object service) throws Exception {
        PrivateSnapshot before = PrivateSnapshot.read(service);
        Process process = new ProcessBuilder("/system/bin/sh", script)
                .redirectErrorStream(true)
                .start();
        Capture capture = new Capture(process.getInputStream());
        Thread worker = new Thread(capture);
        worker.setDaemon(true);
        worker.start();

        boolean finished = process.waitFor(SCRIPT_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        if (!finished) {
            process.destroy();
            process.waitFor(TERMINATION_WAIT_SECONDS, TimeUnit.SECONDS);
        }
        worker.join(CAPTURE_JOIN_MILLISECONDS);

        ParsedEvents output = parseEvents(capture);
        Comparison comparison = before.compareWithCurrent(service);
        int exitCode = finished ? process.exitValue() : -1;
        return new Report(finished, exitCode, capture.complete, output, comparison);
    }

    public static void main(String[] args) {
        try {
            validateInvocation(args);
            Report report = runTrial(args[0], wifiService());
            System.out.println(report.toJson().toString());
            if (!report.successful()) {
                System.exit(1);
            }
        } catch (Throwable failure) {
            // No completion or equality claim is made when any required step failed.
            System.out.println("{\"guard\":\"failed\"}");
            System.exit(1);
        }
    }
}
