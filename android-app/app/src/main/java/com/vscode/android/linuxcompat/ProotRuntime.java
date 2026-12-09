package com.vscode.android.linuxcompat;

import android.content.Context;
import android.util.Log;

import java.io.File;

public final class ProotRuntime implements Runtime {
    private static final String TAG = "ProotRuntime";
    private static final String PROOT_DIR_NAME = "proot";
    private static final String ROOTFS_DIR_NAME = "rootfs";

    private boolean prepared = false;
    private File prootDir;
    private File rootfsDir;
    private File prootBinary;
    private File filesDir;


    @Override
    public String getId() {
        return "proot-ubuntu";
    }


    @Override
    public String getName() {
        return "PRoot Ubuntu (Fallback)";
    }

    @Override
    public boolean supports(ElfInfo info) {
        // PRoot can run anything, but we use it as last resort
        return true;
    }

    @Override
    public void prepare(Context ctx) {
        if (prepared) return;
        this.filesDir = ctx.getFilesDir();
        this.prootDir = new File(filesDir, PROOT_DIR_NAME);
        this.rootfsDir = new File(filesDir, ROOTFS_DIR_NAME);

        // Check if proot binary exists
        this.prootBinary = new File(prootDir, "bin/proot");
        if (!prootBinary.exists()) {
            Log.w(TAG, "PRoot binary not found at " + prootBinary);
            return;
        }

        // Check if rootfs exists
        if (!rootfsDir.exists() || !new File(rootfsDir, "bin/bash").exists()) {
            Log.w(TAG, "Ubuntu rootfs not found at " + rootfsDir);
            return;
        }

        prootBinary.setExecutable(true, false);
        prepared = true;
        Log.i(TAG, "PRoot runtime prepared: proot=" + prootBinary + ", rootfs=" + rootfsDir);
    }

    @Override
    public boolean isAvailable() {
        return prepared && prootBinary != null && prootBinary.exists() && rootfsDir != null && rootfsDir.exists();
    }


    @Override
    public RuntimeInfo getInfo() {
        long size = 0;
        if (rootfsDir != null && rootfsDir.exists()) {
            // Estimate size
            size = 500 * 1024 * 1024; // ~500MB for Ubuntu rootfs
        }
        return new RuntimeInfo(getId(), getName(), "Ubuntu 22.04+",
                rootfsDir != null ? rootfsDir.getAbsolutePath() : "unknown",
                isAvailable(), size,
                prepared ? null : "PRoot binary or rootfs not installed");
    }


    @Override
    public Process execute(ExecRequest request) throws Exception {
        if (!prepared) throw new IllegalStateException("PRoot runtime not prepared");

        String[] cmd = request.getCommand();
        File cwd = request.getWorkingDirectory();
        Map<String, String> env = request.getEnvironment();

        // Build proot command
        // proot -0 -r <rootfs> -b <bind mounts> -- <command>
        StringBuilder prootCmd = new StringBuilder();
        prootCmd.append(prootBinary.getAbsolutePath());
        prootCmd.append(" -0"); // No root required
        prootCmd.append(" -r ").append(rootfsDir.getAbsolutePath());
        prootCmd.append(" -b ").append(filesDir.getAbsolutePath()).append(":/workspace");
        prootCmd.append(" -b /system:/system");
        prootCmd.append(" -b /dev:/dev");
        prootCmd.append(" -b /proc:/proc");
        prootCmd.append(" -b /sys:/sys");
        prootCmd.append(" --");

        // Add the actual command
        for (String arg : cmd) {
            prootCmd.append(" ").append(escapeArg(arg));
        }

        // Execute via shell
        String[] fullCmd = {"/system/bin/sh", "-c", prootCmd.toString()};

        ProcessBuilder pb = new ProcessBuilder(fullCmd);
        if (cwd != null) pb.directory(cwd);
        pb.redirectErrorStream(request.redirectErrorStream());

        Map<String, String> pbEnv = pb.environment();
        pbEnv.putAll(env);
        pbEnv.put("PROOT_TMP_DIR", filesDir.getAbsolutePath() + "/tmp");
        pbEnv.put("HOME", "/workspace/home");

        Log.i(TAG, "Executing via PRoot: " + prootCmd);

        Process process = pb.start();

        StreamDrainer stdoutDrainer = new StreamDrainer(process.getInputStream());
        StreamDrainer stderrDrainer = new StreamDrainer(process.getErrorStream());
        stdoutDrainer.start();
        stderrDrainer.start();

        try {
            boolean finished = process.waitFor(request.getTimeoutMs());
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

    private String escapeArg(String arg) {
        if (arg.contains(" ") || arg.contains("\"") || arg.contains("'")) {
            return "'" + arg.replace("'", "'\\''") + "'";
        }
        return arg;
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
            try (java.io.BufferedReader br = new java.io.BufferedReader(
                    new java.io.InputStreamReader(in, "UTF-8"))) {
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