package com.btmy.wifi7hotspot;

import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Handler;
import android.os.Looper;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.lang.reflect.Method;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import rikka.shizuku.Shizuku;

public class ShellUtils {

    private static final ExecutorService EXECUTOR = Executors.newSingleThreadExecutor();
    private static final Handler MAIN_HANDLER = new Handler(Looper.getMainLooper());

    public interface OutputCallback {
        void onLine(String line);
        void onFinished(int exitCode);
        void onError(Throwable t);
    }

    public static boolean isShizukuAvailable() {
        try {
            return Shizuku.pingBinder();
        } catch (Throwable t) {
            return false;
        }
    }

    public static boolean hasShizukuPermission() {
        if (!isShizukuAvailable()) return false;
        try {
            return Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED;
        } catch (Throwable t) {
            return false;
        }
    }

    public static void requestShizukuPermission(int requestCode) {
        try {
            Shizuku.requestPermission(requestCode);
        } catch (Throwable ignored) {
        }
    }

    public static Process createProcess(String[] cmd) throws Exception {
        if (hasShizukuPermission()) {
            Method m = Shizuku.class.getDeclaredMethod("newProcess", String[].class, String[].class, String.class);
            m.setAccessible(true);
            return (Process) m.invoke(null, cmd, null, null);
        } else {
            return Runtime.getRuntime().exec(cmd);
        }
    }

    public static void ensureAssets(final Context context, final OutputCallback callback) {
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    String[] assets = new String[]{"wifi7core", "binderbridge.dex", "wifi7.sh", "shizuku_watchdog.sh"};
                    for (String asset : assets) {
                        postLine(callback, context.getString(R.string.log_deploy_asset, asset));
                        Process p = createProcess(new String[]{"sh", "-c", "cat > /data/local/tmp/" + asset + " && chmod 755 /data/local/tmp/" + asset});
                        InputStream in = context.getAssets().open(asset);
                        OutputStream out = p.getOutputStream();
                        byte[] buf = new byte[8192];
                        int r;
                        while ((r = in.read(buf)) != -1) {
                            out.write(buf, 0, r);
                        }
                        out.flush();
                        out.close();
                        in.close();
                        int code = p.waitFor();
                        if (code != 0) {
                            postLine(callback, context.getString(R.string.log_deploy_asset_warn, asset, code));
                        }
                    }
                    postLine(callback, context.getString(R.string.log_deploy_success));
                    postFinished(callback, 0);
                } catch (final Throwable t) {
                    postError(callback, t);
                }
            }
        });
    }

    public static void runCommand(final String cmd, final OutputCallback callback) {
        EXECUTOR.execute(new Runnable() {
            @Override
            public void run() {
                try {
                    Process process = createProcess(new String[]{"sh", "-c", cmd});
                    BufferedReader reader = new BufferedReader(new InputStreamReader(process.getInputStream()));
                    BufferedReader errorReader = new BufferedReader(new InputStreamReader(process.getErrorStream()));

                    String line;
                    while ((line = reader.readLine()) != null) {
                        postLine(callback, line);
                    }
                    while ((line = errorReader.readLine()) != null) {
                        postLine(callback, "[err] " + line);
                    }

                    int exitCode = process.waitFor();
                    postFinished(callback, exitCode);
                } catch (final Throwable t) {
                    postError(callback, t);
                }
            }
        });
    }

    private static void postLine(final OutputCallback cb, final String line) {
        if (cb == null) return;
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                cb.onLine(line);
            }
        });
    }

    private static void postFinished(final OutputCallback cb, final int exitCode) {
        if (cb == null) return;
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                cb.onFinished(exitCode);
            }
        });
    }

    private static void postError(final OutputCallback cb, final Throwable t) {
        if (cb == null) return;
        MAIN_HANDLER.post(new Runnable() {
            @Override
            public void run() {
                cb.onError(t);
            }
        });
    }
}
