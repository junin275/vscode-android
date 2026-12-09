package com.vscode.android.linuxcompat;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.util.List;

public final class ElfInfo {
    public enum ElfClass { NONE, ELF32, ELF64 }
    public enum ElfType { NONE, REL, EXEC, DYN, CORE }
    public enum ElfMachine { NONE, ARM, AARCH64, X86, X86_64 }
    public enum LibcType { UNKNOWN, GLIBC, BIONIC, MUSL }

    public static final class Library {
        @NonNull public final String name;
        @Nullable public final String path;
        public final boolean found;

        public Library(@NonNull String name, @Nullable String path, boolean found) {
            this.name = name;
            this.path = path;
            this.found = found;
        }

        @NonNull
        @Override
        public String toString() {
            return name + (found ? " (found" + (path != null ? " at " + path : "") + ")" : " (MISSING)");
        }
    }

    @NonNull public final ElfClass elfClass;
    @NonNull public final ElfType elfType;
    @NonNull public final ElfMachine elfMachine;
    @Nullable public final String interpreter;
    @NonNull public final List<Library> needed;
    @Nullable public final String rpath;
    @Nullable public final String runpath;
    @NonNull public final LibcType libc;
    public final boolean compatible;
    @Nullable public final String error;

    public ElfInfo(@NonNull ElfClass elfClass, @NonNull ElfType elfType, @NonNull ElfMachine elfMachine,
                   @Nullable String interpreter, @NonNull List<Library> needed,
                   @Nullable String rpath, @Nullable String runpath,
                   @NonNull LibcType libc, boolean compatible, @Nullable String error) {
        this.elfClass = elfClass;
        this.elfType = elfType;
        this.elfMachine = elfMachine;
        this.interpreter = interpreter;
        this.needed = needed;
        this.rpath = rpath;
        this.runpath = runpath;
        this.libc = libc;
        this.compatible = compatible;
        this.error = error;
    }

    @NonNull
    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("ElfInfo{")
          .append("class=").append(elfClass)
          .append(", type=").append(elfType)
          .append(", machine=").append(elfMachine)
          .append(", interpreter='").append(interpreter).append('\'')
          .append(", libc=").append(libc)
          .append(", compatible=").append(compatible);
        if (error != null) sb.append(", error='").append(error).append('\'');
        sb.append(", needed=[");
        for (int i = 0; i < needed.size(); i++) {
            if (i > 0) sb.append(", ");
            sb.append(needed.get(i));
        }
        sb.append("]}");
        return sb.toString();
    }
}