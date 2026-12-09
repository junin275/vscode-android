package com.vscode.android.linuxcompat;

import java.io.File;
import java.util.Collections;
import java.util.Map;

public final class ExecRequestImpl implements Runtime.ExecRequest {
    private final String[] command;
    private final File workingDirectory;
    private final Map<String, String> environment;
    private final long timeoutMs;
    private final boolean redirectErrorStream;

    public ExecRequestImpl(String[] command, File workingDirectory,
                           Map<String, String> environment, long timeoutMs,
                           boolean redirectErrorStream) {
        this.command = command;
        this.workingDirectory = workingDirectory;
        this.environment = environment != null ? environment : Collections.emptyMap();
        this.timeoutMs = timeoutMs;
        this.redirectErrorStream = redirectErrorStream;
    }


    @Override
    public String[] getCommand() {
        return command;
    }


    @Override
    public File getWorkingDirectory() {
        return workingDirectory;
    }


    @Override
    public Map<String, String> getEnvironment() {
        return environment;
    }

    @Override
    public long getTimeoutMs() {
        return timeoutMs;
    }

    @Override
    public boolean redirectErrorStream() {
        return redirectErrorStream;
    }

    public static class Builder {
        private String[] command;
        private File workingDirectory;
        private Map<String, String> environment;
        private long timeoutMs = 30000;
        private boolean redirectErrorStream = false;

        public Builder command(String... command) {
            this.command = command;
            return this;
        }

        public Builder workingDirectory(File dir) {
            this.workingDirectory = dir;
            return this;
        }

        public Builder environment(Map<String, String> env) {
            this.environment = env;
            return this;
        }

        public Builder timeoutMs(long ms) {
            this.timeoutMs = ms;
            return this;
        }

        public Builder redirectErrorStream(boolean b) {
            this.redirectErrorStream = b;
            return this;
        }

        public ExecRequestImpl build() {
            return new ExecRequestImpl(command, workingDirectory, environment, timeoutMs, redirectErrorStream);
        }
    }
}