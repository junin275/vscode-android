package com.vscode.android.linuxcompat;

import android.content.Context;
import java.io.File;
import java.util.Map;

public interface Runtime {
    String getId();

    String getName();

    boolean supports(ElfInfo info);

    Process execute(ExecRequest request) throws Exception;

    void prepare(Context ctx);

    boolean isAvailable();

    RuntimeInfo getInfo();

    interface ExecRequest {
        String[] getCommand();
        File getWorkingDirectory();
        Map<String, String> getEnvironment();
        long getTimeoutMs();
        boolean redirectErrorStream();
    }

    interface ExecResult {
        int getExitCode();
        String getStdout();
        String getStderr();
        Exception getException();
    }
}