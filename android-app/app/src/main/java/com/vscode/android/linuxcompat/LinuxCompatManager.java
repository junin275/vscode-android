package com.vscode.android.linuxcompat;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

public final class LinuxCompatManager {
    private static final String TAG = "LinuxCompatManager";
    private static volatile LinuxCompatManager instance;

    private final List<Runtime> runtimes = new ArrayList<>();
    private final Map<String, Runtime> runtimeMap = new ConcurrentHashMap<>();
    private boolean initialized = false;
    private Context context;

    private LinuxCompatManager() {}

    public static LinuxCompatManager getInstance() {
        if (instance == null) {
            synchronized (LinuxCompatManager.class) {
                if (instance == null) instance = new LinuxCompatManager();
            }
        }
        return instance;
    }

    public synchronized void initialize(Context ctx) {
        if (initialized) return;
        this.context = ctx.getApplicationContext();

        // Register runtimes in priority order
        registerRuntime(new AndroidNativeRuntime());
        registerRuntime(new GlibcRuntime());
        registerRuntime(new ProotRuntime());

        // Prepare all runtimes
        for (Runtime rt : runtimes) {
            try {
                rt.prepare(context);
                Log.i(TAG, "Prepared runtime: " + rt.getName() + " (available=" + rt.isAvailable() + ")");
            } catch (Exception e) {
                Log.e(TAG, "Failed to prepare runtime: " + rt.getName(), e);
            }
        }

        initialized = true;
        Log.i(TAG, "LinuxCompatManager initialized with " + runtimes.size() + " runtimes");
    }

    private void registerRuntime(Runtime runtime) {
        runtimes.add(runtime);
        runtimeMap.put(runtime.getId(), runtime);
    }


    public Runtime selectRuntime(ElfInfo info) {
        // Try runtimes in priority order
        for (Runtime rt : runtimes) {
            if (rt.isAvailable() && rt.supports(info)) {
                Log.i(TAG, "Selected runtime '" + rt.getName() + "' for " + info.libc + " binary");
                return rt;
            }
        }
        // Fallback to first available
        for (Runtime rt : runtimes) {
            if (rt.isAvailable()) {
                Log.w(TAG, "Falling back to '" + rt.getName() + "' for " + info.libc + " binary");
                return rt;
            }
        }
        throw new IllegalStateException("No compatible runtime available");
    }


    public Runtime selectRuntime(String runtimeId) {
        Runtime rt = runtimeMap.get(runtimeId);
        if (rt == null) throw new IllegalArgumentException("Unknown runtime: " + runtimeId);
        if (!rt.isAvailable()) throw new IllegalStateException("Runtime not available: " + runtimeId);
        return rt;
    }

    public void execute(ExecRequestImpl request) throws Exception {
        // Analyze the binary first
        String binaryPath = request.getCommand()[0];
        File binary = new File(binaryPath);
        if (!binary.isAbsolute()) {
            // Try to resolve in PATH
            binary = resolveInPath(binaryPath);
        }

        ElfInfo info = ElfDetector.analyze(context, binary);
        Log.i(TAG, "ELF analysis for " + binaryPath + ": " + info);

        Runtime rt = selectRuntime(info);
        rt.execute(request);
    }

    private File resolveInPath(String command) {
        String path = System.getenv("PATH");
        if (path == null) return new File(command);
        for (String dir : path.split(":")) {
            File f = new File(dir, command);
            if (f.exists() && f.canExecute()) return f;
        }
        return new File(command);
    }


    public List<RuntimeInfo> getRuntimeInfos() {
        List<RuntimeInfo> infos = new ArrayList<>();
        for (Runtime rt : runtimes) {
            infos.add(rt.getInfo());
        }
        return Collections.unmodifiableList(infos);
    }

    public boolean isInitialized() {
        return initialized;
    }

    public void shutdown() {
        initialized = false;
        runtimes.clear();
        runtimeMap.clear();
    }
}