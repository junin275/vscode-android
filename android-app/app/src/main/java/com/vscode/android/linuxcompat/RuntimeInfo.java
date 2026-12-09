package com.vscode.android.linuxcompat;

public final class RuntimeInfo {
    public final String id;
    public final String name;
    public final String version;
    public final String path;
    public final boolean available;
    public final long sizeBytes;
    public final String error;

    public RuntimeInfo(String id, String name, String version,
                       String path, boolean available, long sizeBytes,
                       String error) {
        this.id = id;
        this.name = name;
        this.version = version;
        this.path = path;
        this.available = available;
        this.sizeBytes = sizeBytes;
        this.error = error;
    }

    @Override
    public String toString() {
        return "RuntimeInfo{" +
                "id='" + id + '\'' +
                ", name='" + name + '\'' +
                ", version='" + version + '\'' +
                ", path='" + path + '\'' +
                ", available=" + available +
                ", sizeBytes=" + sizeBytes +
                (error != null ? ", error='" + error + '\'' : "") +
                '}';
    }
}