package com.vscode.android.linuxcompat;

import java.util.List;
import java.util.Objects;

public final class ElfInfo {
    public enum ElfClass { NONE, ELF32, ELF64 }
    public enum ElfType { NONE, REL, EXEC, DYN, CORE }
    public enum ElfMachine { NONE, ARM, AARCH64, X86, X86_64 }
    public enum LibcType { UNKNOWN, GLIBC, BIONIC, MUSL }

    public static final class Library {
        public final String name;
        public final String path;
        public final boolean found;

        public Library(String name, String path, boolean found) {
            this.name = Objects.requireNonNull(name, "name");
            this.path = path;
            this.found = found;
        }

        @Override
        public String toString() {
            return name + (found ? " (found" + (path != null ? " at " + path : "") + ")" : " (MISSING)");
        }
    }

    public final ElfClass elfClass;
    public final ElfType elfType;
    public final ElfMachine elfMachine;
    public final String interpreter;
    public final List<Library> needed;
    public final String rpath;
    public final String runpath;
    public final LibcType libc;
    public final boolean compatible;
    public final String error;

    public ElfInfo(ElfClass elfClass, ElfType elfType, ElfMachine elfMachine,
                   String interpreter, List<Library> needed,
                   String rpath, String runpath,
                   LibcType libc, boolean compatible, String error) {
        this.elfClass = Objects.requireNonNull(elfClass, "elfClass");
        this.elfType = Objects.requireNonNull(elfType, "elfType");
        this.elfMachine = Objects.requireNonNull(elfMachine, "elfMachine");
        this.interpreter = interpreter;
        this.needed = Objects.requireNonNull(needed, "needed");
        this.rpath = rpath;
        this.runpath = runpath;
        this.libc = Objects.requireNonNull(libc, "libc");
        this.compatible = compatible;
        this.error = error;
    }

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