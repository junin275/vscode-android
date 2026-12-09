package com.vscode.android.linuxcompat;

import android.content.Context;
import android.util.Log;

import java.io.BufferedReader;
import java.io.File;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.lang.reflect.Method;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public final class LinuxCompatService {
    private static final String TAG = "LinuxCompatService";
    private static final int PORT = 54321; // Localhost port for communication

    private final Context context;
    private final LinuxCompatManager manager;
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private ServerSocket serverSocket;
    private volatile boolean running = false;
    private final Map<Long, Process> activeProcesses = new ConcurrentHashMap<>();

    private static Method processPidMethod;

    static {
        try {
            processPidMethod = Process.class.getMethod("pid");
        } catch (NoSuchMethodException e) {
            Log.w(TAG, "Process.pid() not available, using fallback");
        }
    }

    public LinuxCompatService(Context context) {
        this.context = context.getApplicationContext();
        this.manager = LinuxCompatManager.getInstance();
    }

    public void start() {
        if (running) return;
        running = true;

        executor.execute(() -> {
            try {
                serverSocket = new ServerSocket();
                serverSocket.bind(new InetSocketAddress("127.0.0.1", PORT));
                Log.i(TAG, "LinuxCompatService listening on 127.0.0.1:" + PORT);

                while (running) {
                    try {
                        Socket client = serverSocket.accept();
                        executor.execute(() -> handleClient(client));
                    } catch (IOException e) {
                        if (running) Log.e(TAG, "Accept error", e);
                    }
                }
            } catch (IOException e) {
                Log.e(TAG, "Server socket error", e);
            }
        });
    }

    public void stop() {
        running = false;
        try {
            if (serverSocket != null) serverSocket.close();
        } catch (IOException ignored) {}
        executor.shutdownNow();
        try {
            executor.awaitTermination(5, TimeUnit.SECONDS);
        } catch (InterruptedException ignored) {}
    }

    private long getProcessPid(Process process) {
        if (processPidMethod != null) {
            try {
                return (Long) processPidMethod.invoke(process);
            } catch (Exception e) {
                Log.w(TAG, "Failed to get PID via reflection", e);
            }
        }
        // Fallback: use hashCode as identifier
        return process.hashCode();
    }

    private void handleClient(Socket client) {
        try (BufferedReader in = new BufferedReader(new InputStreamReader(client.getInputStream(), "UTF-8"));
             OutputStreamWriter out = new OutputStreamWriter(client.getOutputStream(), "UTF-8")) {

            String line;
            while ((line = in.readLine()) != null && running) {
                if (line.trim().isEmpty()) continue;

                try {
                    handleRequest(line, out);
                } catch (Exception e) {
                    Log.e(TAG, "Request handling error", e);
                    sendError(out, -1, e.getMessage());
                }
                out.flush();
            }
        } catch (IOException e) {
            Log.w(TAG, "Client disconnected", e);
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {}
        }
    }

    private void handleRequest(String line, OutputStreamWriter out) throws Exception {
        int id = extractId(line);
        if (id == -1) {
            sendError(out, id, "Invalid request format");
            return;
        }

        if (line.contains("\"type\":\"execute\"") || line.contains("\"type\": \"execute\"")) {
            handleExecute(line, id, out);
        } else if (line.contains("\"type\":\"kill\"")) {
            handleKill(line, id, out);
        } else {
            sendError(out, id, "Unknown request type");
        }
    }

    private int extractId(String json) {
        int idStart = json.indexOf("\"id\":");
        if (idStart == -1) return -1;
        idStart += 5;
        int idEnd = json.indexOf(",", idStart);
        if (idEnd == -1) idEnd = json.indexOf("}", idStart);
        try {
            return Integer.parseInt(json.substring(idStart, idEnd).trim());
        } catch (NumberFormatException e) {
            return -1;
        }
    }

    private void handleExecute(String json, int id, OutputStreamWriter out) throws Exception {
        String binary = extractString(json, "binary");
        String[] args = extractStringArray(json, "args");
        String cwd = extractString(json, "cwd");
        long timeout = extractLong(json, "timeout", 30000);

        if (binary == null || binary.isEmpty()) {
            sendError(out, id, "Missing binary path");
            return;
        }

        File binaryFile = new File(binary);
        if (!binaryFile.isAbsolute()) {
            binaryFile = new File("/system/bin", binary);
            if (!binaryFile.exists()) binaryFile = new File("/system/xbin", binary);
        }

        ElfInfo info = ElfDetector.analyze(context, binaryFile);
        Log.i(TAG, "Execute request: " + binary + " -> " + info.libc + " (" + info.compatible + ")");

        Runtime runtime = manager.selectRuntime(info);
        ExecRequestImpl request = new ExecRequestImpl.Builder()
                .command(binaryFile.getAbsolutePath())
                .workingDirectory(cwd != null ? new File(cwd) : context.getFilesDir())
                .environment(System.getenv())
                .timeoutMs(timeout)
                .build();

        Process process = runtime.execute(request);
        long pid = getProcessPid(process);
        activeProcesses.put(pid, process);

        String response = String.format("{\"id\":%d,\"pid\":%d,\"rerouted\":true}", id, pid);
        try {
            out.write(response + "\n");
        } catch (IOException e) {
            Log.e(TAG, "Failed to send execute response", e);
        }
    }

    private void handleKill(String json, int id, OutputStreamWriter out) {
        try {
            long pid = extractLong(json, "pid", -1);
            String signal = extractString(json, "signal");
            if (signal == null || signal.isEmpty()) signal = "SIGTERM";

            Process process = activeProcesses.get(pid);
            if (process != null) {
                process.destroyForcibly();
                activeProcesses.remove(pid);
                sendSuccess(out, id);
            } else {
                sendError(out, id, "Process not found");
            }
        } catch (IOException e) {
            Log.e(TAG, "Failed to send kill response", e);
        }
    }

    private String extractString(String json, String key) {
        String search = "\"" + key + "\":";
        int start = json.indexOf(search);
        if (start == -1) return null;
        start += search.length();
        if (start < json.length() && json.charAt(start) == '"') {
            start++;
            int end = json.indexOf('"', start);
            return end > start ? json.substring(start, end) : "";
        }
        int end = json.indexOf(',', start);
        if (end == -1) end = json.indexOf('}', start);
        return end > start ? json.substring(start, end).trim() : "";
    }

    private String extractString(String json, String key, String defaultValue) {
        String val = extractString(json, key);
        return val != null ? val : defaultValue;
    }

    private String[] extractStringArray(String json, String key) {
        String search = "\"" + key + "\":";
        int start = json.indexOf(search);
        if (start == -1) return new String[0];
        start = json.indexOf('[', start);
        if (start == -1) return new String[0];
        int end = json.indexOf(']', start);
        String arrayContent = json.substring(start + 1, end).trim();
        if (arrayContent.isEmpty()) return new String[0];
        String[] parts = arrayContent.split(",");
        for (int i = 0; i < parts.length; i++) {
            parts[i] = parts[i].trim();
            if (parts[i].startsWith("\"") && parts[i].endsWith("\"")) {
                parts[i] = parts[i].substring(1, parts[i].length() - 1);
            }
        }
        return parts;
    }

    private long extractLong(String json, String key, long defaultValue) {
        String val = extractString(json, key);
        if (val == null) return defaultValue;
        try {
            return Long.parseLong(val);
        } catch (NumberFormatException e) {
            return defaultValue;
        }
    }

    private void sendSuccess(OutputStreamWriter out, int id) throws IOException {
        out.write("{\"id\":" + id + ",\"success\":true}\n");
    }

    private void sendError(OutputStreamWriter out, int id, String error) throws IOException {
        out.write("{\"id\":" + id + ",\"error\":\"" + escapeJson(error) + "\"}\n");
    }

    private String escapeJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n").replace("\r", "\\r");
    }
}