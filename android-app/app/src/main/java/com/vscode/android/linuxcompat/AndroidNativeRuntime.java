package com.vscode.android.linuxcompat;

import android.content.Context;
import android.content.pm.ApplicationInfo;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.InputStreamReader;
import java.util.Map;
import java.util.concurrent.TimeUnit;

public final class AndroidNativeRuntime implements Runtime {
    private static final String TAG = "AndroidNativeRuntime";
    private boolean prepared = false;
    private File nativeLibDir;
    private File filesDir;


    @Override
    public String getId() {
        return "android-native";
    }


    @Override
    public String getName() {
        return "Android Native (Bionic)";
    }

    @Override
    public boolean supports(ElfInfo info) {
        return info.libc == ElfInfo.LibcType.BIONIC || info.libc == ElfInfo.LibcType.UNKNOWN;
    }

    @Override
    public void prepare(Context ctx) {
        if (prepared) return;
        this.filesDir = ctx.getFilesDir();
        try {
            ApplicationInfo appInfo = ctx.getApplicationInfo();
            this.nativeLibDir = new File(appInfo.nativeLibraryDir);
        } catch (Exception e) {
            Log.w(TAG, "Failed to get nativeLibraryDir", e);
            this.nativeLibDir = new File(filesDir, "lib");
        }
        prepared = true;
        Log.i(TAG, "Prepared: nativeLibDir=" + nativeLibDir + ", filesDir=" + filesDir);
    }

    @Override
    public boolean isAvailable() {
        return prepared && nativeLibDir != null && nativeLibDir.exists();
    }


    @Override
    public RuntimeInfo getInfo() {
        long size = 0;
        if (nativeLibDir != null && nativeLibDir.exists()) {
            File[] libs = nativeLibDir.listFiles((dir, name) -> name.endsWith(".so"));
            if (libs != null) {
                for (File lib : libs) size += lib.length();
            }
        }
        return new RuntimeInfo(getId(), getName(), "system", nativeLibDir != null ? nativeLibDir.getAbsolutePath() : "unknown",
                isAvailable(), size, null);
    }


    @Override
    public Process execute(ExecRequest request) throws Exception {
        if (!prepared) throw new IllegalStateException("Runtime not prepared");

        String[] cmd = request.getCommand();
        File cwd = request.getWorkingDirectory();
        Map<String, String> env = request.getEnvironment();

        ProcessBuilder pb = new ProcessBuilder(cmd);
        if (cwd != null) pb.directory(cwd);
        pb.redirectErrorStream(request.redirectErrorStream());

        Map<String, String> pbEnv = pb.environment();
        pbEnv.putAll(env);

        // Ensure LD_LIBRARY_PATH includes our native libs
        String ldPath = pbEnv.get("LD_LIBRARY_PATH");
        String newLdPath = nativeLibDir.getAbsolutePath();
        if (ldPath != null && !ldPath.isEmpty()) {
            newLdPath = newLdPath + ":" + ldPath;
        }
        pbEnv.put("LD_LIBRARY_PATH", newLdPath);

        // Ensure PATH includes system binaries
        String path = pbEnv.get("PATH");
        if (path == null || !path.contains("/system/bin")) {
            pbEnv.put("PATH", "/system/bin:/system/xbin:" + (path != null ? path : ""));
        }

        Log.i(TAG, "Executing: " + String.join(" ", cmd) + " in " + (cwd != null ? cwd.getAbsolutePath() : "default"));

        Process process = pb.start();

        // Drain streams asynchronously
        StreamDrainer stdoutDrainer = new StreamDrainer(process.getInputStream());
        StreamDrainer stderrDrainer = new StreamDrainer(process.getErrorStream());
        stdoutDrainer.start();
        stderrDrainer.start();

        try {
            boolean finished = process.waitFor(request.getTimeoutMs(), TimeUnit.MILLISECONDS);
            if (!finished) {
                process.destroyForcibly();
                throw new RuntimeException("Process timed out after " + request.getTimeoutMs() + "ms");
            }
            stdoutDrainer.join(5000);
            stderrDrainer.join(5000);
        } catch (InterruptedException e) {
            process.destroyForcibly();
            Thread.currentThread().interrupt();
            throw e;
        }

        return process;
    }

    private static final class StreamDrainer extends Thread {
        private final java.io.InputStream in;
        private final StringBuilder sb = new StringBuilder();

        StreamDrainer(java.io.InputStream in) {
            this.in = in;
            setDaemon(true);
        }

        @Override
        public void run() {
            try (BufferedReader br = new BufferedReader(new InputStreamReader(in, "UTF-8"))) {
                String line;
                while ((line = br.readLine()) != null) {
                    synchronized (sb) {
                        sb.append(line).append('\n');
                    }
                }
            } catch (Exception ignored) {}
        }

        String text() {
            synchronized (sb) {
                return sb.toString();
            }
        }
    }
}