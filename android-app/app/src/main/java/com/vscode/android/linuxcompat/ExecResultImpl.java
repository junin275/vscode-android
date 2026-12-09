package com.vscode.android.linuxcompat;

public final class ExecResultImpl implements Runtime.ExecResult {
    private final int exitCode;
    private final String stdout;
    private final String stderr;
    private final Exception exception;

    public ExecResultImpl(int exitCode, String stdout, String stderr,
                          Exception exception) {
        this.exitCode = exitCode;
        this.stdout = stdout;
        this.stderr = stderr;
        this.exception = exception;
    }

    @Override
    public int getExitCode() {
        return exitCode;
    }


    @Override
    public String getStdout() {
        return stdout;
    }


    @Override
    public String getStderr() {
        return stderr;
    }


    @Override
    public Exception getException() {
        return exception;
    }


    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append("ExecResult{exitCode=").append(exitCode);
        if (!stdout.isEmpty()) sb.append(", stdout=").append(stdout.length()).append(" chars");
        if (!stderr.isEmpty()) sb.append(", stderr=").append(stderr.length()).append(" chars");
        if (exception != null) sb.append(", exception=").append(exception);
        sb.append('}');
        return sb.toString();
    }
}