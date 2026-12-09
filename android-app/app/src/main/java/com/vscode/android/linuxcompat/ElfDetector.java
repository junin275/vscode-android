package com.vscode.android.linuxcompat;

import android.content.Context;
import android.util.Log;

import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;

public final class ElfDetector {
    private static final String TAG = "ElfDetector";
    private static final ConcurrentHashMap<String, ElfInfo> cache = new ConcurrentHashMap<>();

    static {
        try {
            System.loadLibrary("elfdetect");
        } catch (UnsatisfiedLinkError e) {
            Log.e(TAG, "Failed to load elfdetect library", e);
        }
    }

    private static native long nativeAnalyze(String path);
    private static native void nativeFree(long ptr);
    private static native String nativeGetError(long ptr);
    private static native int nativeGetClass(long ptr);
    private static native int nativeGetType(long ptr);
    private static native int nativeGetMachine(long ptr);
    private static native String nativeGetInterpreter(long ptr);
    private static native int nativeGetNeededCount(long ptr);
    private static native String nativeGetNeededName(long ptr, int index);
    private static native int nativeGetNeededFound(long ptr, int index);
    private static native String nativeGetNeededPath(long ptr, int index);
    private static native String nativeGetRpath(long ptr);
    private static native String nativeGetRunpath(long ptr);
    private static native int nativeGetLibc(long ptr);
    private static native int nativeGetCompatible(long ptr);

    private ElfDetector() {}

    public static ElfInfo analyze(@NonNull Context ctx, @NonNull File file) {
        String absPath = file.getAbsolutePath();
        ElfInfo cached = cache.get(absPath);
        if (cached != null) return cached;

        long ptr = nativeAnalyze(absPath);
        if (ptr == 0) {
            return new ElfInfo(
                ElfInfo.ElfClass.NONE, ElfInfo.ElfType.NONE, ElfInfo.ElfMachine.NONE,
                null, List.of(), null, null,
                ElfInfo.LibcType.UNKNOWN, false, "Native analysis returned null"
            );
        }

        try {
            ElfInfo info = parseNative(ptr);
            cache.put(absPath, info);
            return info;
        } finally {
            nativeFree(ptr);
        }
    }

    public static ElfInfo analyze(@NonNull Context ctx, @NonNull String path) {
        return analyze(ctx, new File(path));
    }

    private static ElfInfo parseNative(long ptr) {
        int clazz = nativeGetClass(ptr);
        int type = nativeGetType(ptr);
        int machine = nativeGetMachine(ptr);
        int libc = nativeGetLibc(ptr);
        int compatible = nativeGetCompatible(ptr);

        String interpreter = nativeGetInterpreter(ptr);
        String rpath = nativeGetRpath(ptr);
        String runpath = nativeGetRunpath(ptr);
        String error = nativeGetError(ptr);

        List<ElfInfo.Library> needed = new ArrayList<>();
        int count = nativeGetNeededCount(ptr);
        for (int i = 0; i < count; i++) {
            String name = nativeGetNeededName(ptr, i);
            boolean found = nativeGetNeededFound(ptr, i) == 1;
            String path = nativeGetNeededPath(ptr, i);
            needed.add(new ElfInfo.Library(name, path, found));
        }

        return new ElfInfo(
            ElfInfo.ElfClass.values()[clazz],
            ElfInfo.ElfType.values()[type],
            ElfInfo.ElfMachine.values()[machine],
            interpreter != null && !interpreter.isEmpty() ? interpreter : null,
            needed,
            rpath != null && !rpath.isEmpty() ? rpath : null,
            runpath != null && !runpath.isEmpty() ? runpath : null,
            ElfInfo.LibcType.values()[libc],
            compatible == 1,
            error != null && !error.isEmpty() ? error : null
        );
    }

    public static void clearCache() {
        cache.clear();
    }
}