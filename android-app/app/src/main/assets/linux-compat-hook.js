// Linux Compatibility Layer - Node.js Hook
// Injected into extension host via --require
// Intercepts child_process.spawn/execFile and routes to Java compat layer

const { spawn: originalSpawn, spawnSync: originalSpawnSync, execFile: originalExecFile } = require('child_process');
const net = require('net');
const fs = require('fs');
const path = require('path');

const SOCKET_PATH = '/data/user/0/com.vscode.android/files/linux-compat.sock';
const HEARTBEAT_INTERVAL = 30000;

let socket = null;
let requestId = 0;
const pendingRequests = new Map();

function connect() {
    return new Promise((resolve, reject) => {
        socket = net.createConnection(SOCKET_PATH, () => {
            console.log('[LinuxCompat] Connected to Java compatibility layer');
            resolve();
        });
        socket.on('error', (err) => {
            console.error('[LinuxCompat] Connection error:', err.message);
            reject(err);
        });
        socket.on('close', () => {
            console.log('[LinuxCompat] Connection closed');
            socket = null;
        });
    });
}

function sendRequest(request) {
    return new Promise((resolve, reject) => {
        if (!socket || socket.destroyed) {
            reject(new Error('Socket not connected'));
            return;
        }

        const id = ++requestId;
        const message = JSON.stringify({ id, ...request }) + '\n';

        pendingRequests.set(id, { resolve, reject, timestamp: Date.now() });

        socket.write(message, (err) => {
            if (err) {
                pendingRequests.delete(id);
                reject(err);
            }
        });

        // Timeout after 60 seconds
        setTimeout(() => {
            if (pendingRequests.has(id)) {
                pendingRequests.delete(id);
                reject(new Error('Request timeout'));
            }
        }, 60000);
    });
}

function handleResponse(data) {
    const lines = data.trim().split('\n');
    for (const line of lines) {
        try {
            const response = JSON.parse(line);
            const request = pendingRequests.get(response.id);
            if (request) {
                pendingRequests.delete(response.id);
                if (response.error) {
                    request.reject(new Error(response.error));
                } else {
                    request.resolve(response);
                }
            }
        } catch (e) {
            console.error('[LinuxCompat] Failed to parse response:', e);
        }
    }
}

// Initialize connection
let connecting = false;
async function ensureConnected() {
    if (socket && !socket.destroyed) return;
    if (connecting) {
        // Wait for existing connection attempt
        await new Promise(r => setTimeout(r, 100));
        return ensureConnected();
    }
    connecting = true;
    try {
        await connect();
        socket.on('data', handleResponse);
    } finally {
        connecting = false;
    }
}

// Buffer for when not connected
const commandBuffer = [];
let bufferFlushing = false;

async function flushBuffer() {
    if (bufferFlushing || commandBuffer.length === 0) return;
    bufferFlushing = true;
    try {
        await ensureConnected();
        for (const cmd of commandBuffer) {
            await sendRequest(cmd);
        }
        commandBuffer.length = 0;
    } finally {
        bufferFlushing = false;
    }
}

function wrapSpawn(original, isSync) {
    return function(command, args, options) {
        const binary = command;
        const fullArgs = args || [];
        const opts = options || {};

        // Skip if already handled or if it's a Node.js internal command
        if (opts._linuxCompatHandled) {
            return original.call(this, command, args, options);
        }

        // Resolve binary path
        let binaryPath = binary;
        if (!path.isAbsolute(binary)) {
            // Try to resolve in PATH
            const paths = (process.env.PATH || '').split(':');
            for (const p of paths) {
                const candidate = path.join(p, binary);
                try {
                    if (fs.existsSync(candidate) && fs.statSync(candidate).isFile()) {
                        binaryPath = candidate;
                        break;
                    }
                } catch (e) {}
            }
        }

        const request = {
            type: 'execute',
            binary: binaryPath,
            args: fullArgs,
            options: {
                cwd: opts.cwd || process.cwd(),
                env: opts.env || process.env,
                timeout: opts.timeout || 30000,
                windowsHide: opts.windowsHide,
                detached: opts.detached,
                uid: opts.uid,
                gid: opts.gid,
                shell: opts.shell,
            },
            isSync,
        };

        if (isSync) {
            // For sync, we can't easily proxy, so fall back to original
            // But we can still analyze and log
            console.log('[LinuxCompat] spawnSync:', binaryPath, fullArgs);
            return original.call(this, command, args, options);
        }

        // Async spawn - proxy to Java
        return new Promise((resolve, reject) => {
            const child = original.call(this, command, args, options);
            child._linuxCompatHandled = true;

            // Send to Java for potential rerouting
            sendRequest(request).then(response => {
                if (response.rerouted) {
                    // Java handled it, we need to replace the child process
                    child.kill();
                    // The Java side will manage the actual process
                    // We return a compatible ChildProcess-like object
                    resolve(createProxyChildProcess(response));
                } else {
                    // Java didn't reroute, use original
                    resolve(child);
                }
            }).catch(err => {
                console.warn('[LinuxCompat] Proxy failed, using original:', err.message);
                resolve(child);
            });
        });
    };
}

function createProxyChildProcess(response) {
    // Create a ChildProcess-like object that proxies to Java-managed process
    const EventEmitter = require('events');
    const proxy = new EventEmitter();
    proxy.pid = response.pid;
    proxy.killed = false;
    proxy.exitCode = null;
    proxy.signalCode = null;

    proxy.stdin = {
        write: (data) => sendRequest({ type: 'stdin', pid: response.pid, data }),
        end: () => sendRequest({ type: 'stdin_end', pid: response.pid }),
        on: () => {},
    };

    proxy.stdout = {
        on: (event, cb) => {
            if (event === 'data') {
                // Java will push stdout data via events
                sendRequest({ type: 'subscribe_stdout', pid: response.pid }).then(r => {
                    // Handle streaming
                });
            }
        },
        pipe: (dest) => {
            // Proxy pipe
        },
    };

    proxy.stderr = {
        on: (event, cb) => {},
        pipe: (dest) => {},
    };

    proxy.kill = (signal) => {
        sendRequest({ type: 'kill', pid: response.pid, signal });
        proxy.killed = true;
    };

    proxy.on('exit', (code, signal) => {
        proxy.exitCode = code;
        proxy.signalCode = signal;
        proxy.emit('close', code, signal);
    });

    return proxy;
}

// Replace child_process methods
const childProcess = require('child_process');
childProcess.spawn = wrapSpawn(childProcess.spawn, false);
childProcess.spawnSync = wrapSpawn(childProcess.spawnSync, true);

// Also wrap execFile
const originalExecFile = childProcess.execFile;
childProcess.execFile = function(command, args, options, callback) {
    // Similar wrapping logic
    return originalExecFile.call(this, command, args, options, callback);
};

console.log('[LinuxCompat] Hook installed - child_process.spawn/spawnSync wrapped');

// Handle cleanup
process.on('exit', () => {
    if (socket && !socket.destroyed) {
        socket.end();
    }
});