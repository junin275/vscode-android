package com.vscode.android.linuxcompat;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;

public final class GlibcRuntime implements Runtime {
    private static final String TAG = "GlibcRuntime";
    private static final String GLIBC_DIR_NAME = "glibc";
    private static final String[] REQUIRED_LIBS = {
            "libc.so.6", "libm.so.6", "libdl.so.2", "libpthread.so.0",
            "librt.so.1", "libstdc++.so.6", "libgcc_s.so.1", "ld-linux-aarch64.so.1"
    };

    private boolean prepared = false;
    private File glibcDir;
    private File filesDir;
    private final Map<String, String> libraryMap = new ConcurrentHashMap<>();


    @Override
    public String getId() {
        return "glibc";
    }


    @Override
    public String getName() {
        return "Linux ARM64 (glibc)";
    }

    @Override
    public boolean supports(ElfInfo info) {
        return info.libc == ElfInfo.LibcType.GLIBC;
    }

    @Override
    public void prepare(Context ctx) {
        if (prepared) return;
        this.filesDir = ctx.getFilesDir();
        this.glibcDir = new File(filesDir, GLIBC_DIR_NAME);

        if (!glibcDir.exists()) {
            extractGlibcFromAssets(ctx);
        }

        // Verify all required libraries exist
        boolean allPresent = true;
        for (String lib : REQUIRED_LIBS) {
            File libFile = new File(glibcDir, lib);
            if (libFile.exists()) {
                libraryMap.put(lib, libFile.getAbsolutePath());
            } else {
                Log.w(TAG, "Missing required library: " + lib);
                allPresent = false;
            }
        }

        if (allPresent) {
            prepared = true;
            Log.i(TAG, "Glibc runtime prepared at: " + glibcDir.getAbsolutePath());
        } else {
            Log.e(TAG, "Glibc runtime incomplete - some libraries missing");
        }
    }

    private void extractGlibcFromAssets(Context ctx) {
        glibcDir.mkdirs();
        try {
            String[] assets = ctx.getAssets().list(GLIBC_DIR_NAME);
            if (assets == null || assets.length == 0) {
                Log.w(TAG, "No glibc assets found, creating stub directory");
                return;
            }
            for (String asset : assets) {
                File outFile = new File(glibcDir, asset);
                try (InputStream in = ctx.getAssets().open(GLIBC_DIR_NAME + "/" + asset);
                     FileOutputStream out = new FileOutputStream(outFile)) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = in.read(buffer)) > 0) {
                        out.write(buffer, 0, len);
                    }
                }
                outFile.setExecutable(true, false);
            }
            Log.i(TAG, "Extracted " + assets.length + " glibc libraries from assets");
        } catch (Exception e) {
            Log.e(TAG, "Failed to extract glibc from assets", e);
        }
    }

    @Override
    public boolean isAvailable() {
        return prepared && glibcDir != null && glibcDir.exists();
    }


    @Override
    public RuntimeInfo getInfo() {
        long size = 0;
        if (glibcDir != null && glibcDir.exists()) {
            File[] libs = glibcDir.listFiles();
            if (libs != null) {
                for (File lib : libs) size += lib.length();
            }
        }
        return new RuntimeInfo(getId(), getName(), "2.38+", glibcDir != null ? glibcDir.getAbsolutePath() : "unknown",
                isAvailable(), size, prepared ? null : "Libraries not fully extracted");
    }


    @Override
    public Process execute(ExecRequest request) throws Exception {
        if (!prepared) throw new IllegalStateException("Glibc runtime not prepared");

        String[] cmd = request.getCommand();
        File cwd = request.getWorkingDirectory();
        Map<String, String> env = request.getEnvironment();

        // Use the custom dynamic linker from our glibc
        String linker = libraryMap.get("ld-linux-aarch64.so.1");
        if (linker == null) {
            linker = new File(glibcDir, "ld-linux-aarch64.so.1").getAbsolutePath();
        }

        // Build command with custom linker
        String[] fullCmd = new String[cmd.length + 1];
        fullCmd[0] = linker;
        fullCmd[1] = "--library-path";
        fullCmd[2] = glibcDir.getAbsolutePath();
        System.arraycopy(cmd, 0, fullCmd, 3, cmd.length);

        ProcessBuilder pb = new ProcessBuilder(fullCmd);
        if (cwd != null) pb.directory(cwd);
        pb.redirectErrorStream(request.redirectErrorStream());

        Map<String, String> pbEnv = pb.environment();
        pbEnv.putAll(env);

        // Critical: Set LD_LIBRARY_PATH to our glibc directory FIRST
        pbEnv.put("LD_LIBRARY_PATH", glibcDir.getAbsolutePath());

        // Also set these for the dynamic linker
        pbEnv.put("LDSO_PATH", glibcDir.getAbsolutePath());

        Log.i(TAG, "Executing via glibc: " + String.join(" ", fullCmd));

        Process process = pb.start();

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