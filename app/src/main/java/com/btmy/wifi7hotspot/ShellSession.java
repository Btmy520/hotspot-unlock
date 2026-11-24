package com.btmy.wifi7hotspot;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One authorized shell reused by sequential commands. No Android dependencies.
 * A reader drains output while large deployment scripts are being written.
 */
final class ShellSession implements AutoCloseable {
    private static final class Event {
        final String line;
        final IOException error;

        Event(String line, IOException error) {
            this.line = line;
            this.error = error;
        }
    }

    static final class CommandTimeoutException extends IOException {
        CommandTimeoutException() {
            super("Privileged shell command timed out");
        }
    }

    private static final int INLINE_WRITE_LIMIT_BYTES = 16384;

    private final OutputStream input;
    private final Runnable stopProcess;
    private final BlockingQueue<Event> output = new LinkedBlockingQueue<>(256);
    private final Thread reader;
    private volatile boolean open = true;
    private final AtomicBoolean closed = new AtomicBoolean();

    ShellSession(InputStream outputStream, OutputStream input, Runnable stopProcess) {
        this.input = input;
        this.stopProcess = stopProcess;
        reader = new Thread(() -> readOutput(outputStream), "privilege-output");
        reader.setDaemon(true);
        reader.start();
    }

    private void readOutput(InputStream stream) {
        try (BufferedReader lines = new BufferedReader(
                new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = lines.readLine()) != null) {
                output.put(new Event(line, null));
            }
            output.put(new Event(null, new IOException("Privileged shell disconnected")));
        } catch (IOException error) {
            output.offer(new Event(null, error));
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        } finally {
            open = false;
        }
    }

    boolean isOpen() {
        return open;
    }

    /** Quotes one shell argument, including quotes, newlines and substitutions. */
    static String quote(String value) {
        return "'" + value.replace("'", "'\"'\"'") + "'";
    }

    /**
     * Runs a script in a subshell, preserving the authorized parent session.
     * The deadline covers both stdin writes and output reads. A timed-out session
     * is discarded, never reused with a partially consumed command protocol.
     */
    synchronized int execute(String script, long timeoutMillis, Consumer<String> onLine)
            throws IOException, InterruptedException {
        if (!open) throw new IOException("Privileged shell disconnected");
        String marker = "WIFI7_EXIT_" + UUID.randomUUID().toString().replace("-", "");
        String scriptDelimiter = marker + "_SCRIPT";
        String duration = String.format(Locale.ROOT, "%.3f", timeoutMillis / 1000.0);
        // timeout owns a process group, so a stuck command cannot keep running
        // after its parent session is discarded. Heredoc avoids exec argv limits.
        String framed = "timeout -k 0.5 " + duration + " sh <<'" + scriptDelimiter + "'\n"
                + script + "\n" + scriptDelimiter + "\n"
                + "printf '\\n" + marker + ":%s\\n' \"$?\"\n";
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMillis + 1500);

        // Short commands (< 16 KiB) fit comfortably inside the kernel pipe buffer without blocking,
        // avoiding a 1 MiB pthread allocation on every status/telemetry poll. Large deployment
        // heredocs still stream asynchronously so the caller can enforce the deadline.
        byte[] framedBytes = framed.getBytes(StandardCharsets.UTF_8);
        if (framedBytes.length <= INLINE_WRITE_LIMIT_BYTES) {
            try {
                input.write(framedBytes);
                input.flush();
            } catch (IOException error) {
                close();
                throw error;
            }
        } else {
            Thread writer = new Thread(() -> {
                try {
                    input.write(framedBytes);
                    input.flush();
                } catch (IOException error) {
                    output.offer(new Event(null, error));
                }
            }, "privilege-input");
            writer.setDaemon(true);
            writer.start();
        }

        try {
            while (true) {
                long remaining = deadline - System.nanoTime();
                Event event = remaining > 0 ? output.poll(remaining, TimeUnit.NANOSECONDS) : null;
                if (event == null) throw new CommandTimeoutException();
                if (event.error != null) throw event.error;
                if (event.line.startsWith(marker + ":")) {
                    try {
                        int exitCode = Integer.parseInt(event.line.substring(marker.length() + 1));
                        if (exitCode == 124) throw new CommandTimeoutException();
                        return exitCode;
                    } catch (NumberFormatException invalidFrame) {
                        throw new IOException("Invalid shell completion marker", invalidFrame);
                    }
                }
                if (onLine != null) onLine.accept(event.line);
            }
        } catch (IOException | InterruptedException failure) {
            close();
            throw failure;
        }
    }

    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) return;
        open = false;
        output.offer(new Event(null, new IOException("Privileged shell closed")));
        reader.interrupt();
        // Closing a remote Binder or a blocked pipe must not block the UI that
        // invalidated the session. The reader owns and closes the output stream.
        Thread cleanup = new Thread(() -> {
            try {
                stopProcess.run();
            } catch (RuntimeException ignored) {
                // A dead remote service cannot be stopped a second time.
            } finally {
                try {
                    input.close();
                } catch (IOException ignored) {
                    // The process may already have closed its end of the pipe.
                }
            }
        }, "privilege-cleanup");
        cleanup.setDaemon(true);
        cleanup.start();
    }
}
