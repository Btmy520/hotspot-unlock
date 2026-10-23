package com.btmy.wifi7hotspot;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

/** Host regression tests: uses ordinary local shells, never su, ADB or Wi-Fi controls. */
public final class ShellSessionTest {
    private static int checks;

    public static void main(String[] args) throws Exception {
        identityValidation();
        sixGhzAccessPolicy();
        outputAndNonzeroExit();
        quotingAndSyntaxIsolation();
        largeDeploymentAndFailure();
        timeoutStopsDelayedWrite();
        closeUnblocksPendingRead();
        disconnectedShellIsNotReusable();
        System.out.println("PASS: " + checks + " privilege/session assertions");
    }

    private static ShellSession start() throws IOException {
        Process process = new ProcessBuilder("sh", "-c", "exec 2>&1; exec sh")
                .redirectErrorStream(true).start();
        return new ShellSession(process.getInputStream(), process.getOutputStream(), process::destroy);
    }

    private static void check(boolean condition, String message) {
        checks++;
        if (!condition) throw new AssertionError(message);
    }

    private static void identityValidation() {
        check(PrivilegeState.acceptsUid(PrivilegeState.Backend.ROOT, 0), "root identity accepted");
        check(!PrivilegeState.acceptsUid(PrivilegeState.Backend.ROOT, 2000), "shell is not direct root");
        check(PrivilegeState.acceptsUid(PrivilegeState.Backend.SHIZUKU, 0), "root Shizuku accepted");
        check(PrivilegeState.acceptsUid(PrivilegeState.Backend.SHIZUKU, 2000), "shell Shizuku accepted");
        for (PrivilegeState.Backend backend : PrivilegeState.Backend.values()) {
            check(!PrivilegeState.acceptsUid(backend, 10381), "App UID must never be privileged");
            try {
                new PrivilegeState(backend, PrivilegeState.Availability.READY, 10381, "");
                throw new AssertionError("Unprivileged READY state accepted");
            } catch (IllegalArgumentException expected) {
                checks++;
            }
        }
    }

    private static void sixGhzAccessPolicy() {
        for (PrivilegeState.Availability availability : PrivilegeState.Availability.values()) {
            PrivilegeState directRoot = new PrivilegeState(PrivilegeState.Backend.ROOT,
                    availability, PrivilegeState.ROOT_UID, "");
            check(directRoot.canUse6Ghz() == (availability == PrivilegeState.Availability.READY),
                    "6 GHz requires ready direct root");
            for (int uid : new int[] {PrivilegeState.ROOT_UID, PrivilegeState.SHELL_UID}) {
                PrivilegeState shizuku = new PrivilegeState(PrivilegeState.Backend.SHIZUKU,
                        availability, uid, "");
                check(!shizuku.canUse6Ghz(), "6 GHz stays unavailable in the ADB/Shizuku channel");
            }
        }
    }

    private static void outputAndNonzeroExit() throws Exception {
        try (ShellSession shell = start()) {
            List<String> lines = new ArrayList<>();
            int exit = shell.execute("printf 'stdout\\n'; printf 'stderr\\n' >&2; exit 7", 2000, lines::add);
            check(exit == 7, "nonzero status must propagate");
            check(lines.contains("stdout") && lines.contains("stderr"), "both output streams drained");
            check(shell.execute("printf next", 2000, null) == 0, "ordinary command failure keeps session usable");
            check(shell.execute("sh -c 'read value' </dev/null", 2000, null) != 0, "no command consumes protocol input");
            check(shell.execute("true", 2000, null) == 0, "session survives stdin consumer");
        }
    }

    private static void quotingAndSyntaxIsolation() throws Exception {
        Path directory = Files.createTempDirectory("wifi7-quote-");
        Path sentinel = directory.resolve("must-not-exist");
        String payload = "a'$(touch " + sentinel + ")`id`; trailing";
        try (ShellSession shell = start()) {
            List<String> lines = new ArrayList<>();
            check(shell.execute("printf '%s\\n' " + ShellSession.quote(payload), 2000, lines::add) == 0,
                    "quoted command executes");
            check(lines.contains(payload) && !Files.exists(sentinel), "shell metacharacters remain literal");
            check(shell.execute("echo '", 2000, null) != 0, "syntax error returns nonzero");
            check(shell.execute("true", 2000, null) == 0, "syntax error cannot swallow completion protocol");
        } finally {
            Files.deleteIfExists(sentinel);
            Files.delete(directory);
        }
    }

    private static void largeDeploymentAndFailure() throws Exception {
        Path directory = Files.createTempDirectory("wifi7-deploy-");
        Path destination = directory.resolve("core");
        Path pending = directory.resolve("core.tmp");
        byte[] payload = new byte[900000];
        for (int i = 0; i < payload.length; i++) payload[i] = (byte) (i % 251);
        String script = "set -e\nbase64 -d > " + ShellSession.quote(pending.toString())
                + " <<'ASSET_END'\n" + Base64.getEncoder().encodeToString(payload)
                + "\nASSET_END\nchmod 755 " + ShellSession.quote(pending.toString())
                + "\nmv -f " + ShellSession.quote(pending.toString()) + " " + ShellSession.quote(destination.toString());
        try (ShellSession shell = start()) {
            check(shell.execute(script, 5000, null) == 0, "asset larger than exec argv limit deploys");
            check(java.util.Arrays.equals(payload, Files.readAllBytes(destination)), "binary contents preserved");
            int exit = shell.execute("set -e\nfalse\nprintf overwritten > "
                    + ShellSession.quote(destination.toString()), 2000, null);
            check(exit != 0, "deployment step failure propagates");
            check(java.util.Arrays.equals(payload, Files.readAllBytes(destination)), "failure blocks following writes");
        } finally {
            Files.deleteIfExists(pending);
            Files.deleteIfExists(destination);
            Files.delete(directory);
        }
    }

    private static void timeoutStopsDelayedWrite() throws Exception {
        Path directory = Files.createTempDirectory("wifi7-timeout-");
        Path sentinel = directory.resolve("must-not-exist");
        try (ShellSession shell = start()) {
            long begin = System.nanoTime();
            try {
                shell.execute("sleep 0.6; printf late > " + ShellSession.quote(sentinel.toString()), 100, null);
                throw new AssertionError("Timeout did not fire");
            } catch (ShellSession.CommandTimeoutException expected) {
                check(TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - begin) < 2500, "timeout bounded");
            }
            Thread.sleep(800);
            check(!Files.exists(sentinel), "timed-out command group cannot perform a delayed mutation");
            check(!shell.isOpen(), "timed-out session discarded");
        } finally {
            Files.deleteIfExists(sentinel);
            Files.delete(directory);
        }
    }

    private static void closeUnblocksPendingRead() throws Exception {
        try (ShellSession shell = start()) {
            CompletableFuture<Boolean> pending = CompletableFuture.supplyAsync(() -> {
                try {
                    shell.execute("sleep 0.4", 2000, null);
                    return false;
                } catch (IOException expected) {
                    return true;
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    return false;
                }
            });
            Thread.sleep(50);
            shell.close();
            check(pending.get(1, TimeUnit.SECONDS), "closed transport releases waiting caller");
            check(!shell.isOpen(), "old channel stays invalid after close");
        }
    }

    private static void disconnectedShellIsNotReusable() throws Exception {
        try (ShellSession shell = start()) {
            shell.close();
            try {
                shell.execute("printf should-not-run", 100, null);
                throw new AssertionError("Closed session accepted command");
            } catch (IOException expected) {
                checks++;
            }
        }
    }
}
