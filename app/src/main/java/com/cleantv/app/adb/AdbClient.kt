package com.cleantv.app.adb

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicInteger

/**
 * Pure-Kotlin ADB over TCP/Wi-Fi protocol client.
 * Handles handshake, RSA auth, TV authorization dialog, and shell command execution.
 */
class AdbClient(private val crypto: AdbCrypto) {

    private var socket: Socket? = null
    private var input: DataInputStream? = null
    private var output: OutputStream? = null
    private var maxData = 4096
    private val localIdCounter = AtomicInteger(1)
    private val ioMutex = Mutex()

    @Volatile
    var isConnected: Boolean = false
        private set

    @Volatile
    var connectedHost: String? = null
        private set

    @Volatile
    var connectedPort: Int = 5555
        private set

    data class AdbMessage(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray
    )

    /**
     * Connects to an Android TV / Fire TV over ADB TCP/IP (default port 5555).
     * Calls [onAwaitingAuth] if the user needs to click "Allow" on the TV screen.
     */
    suspend fun connect(
        host: String,
        port: Int = 5555,
        timeoutMs: Int = 8000,
        authTimeoutMs: Int = 45000,
        onAwaitingAuth: (() -> Unit)? = null
    ): Result<Unit> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            try {
                closeInternal()
                val sock = Socket()
                sock.connect(InetSocketAddress(host, port), timeoutMs)
                sock.soTimeout = authTimeoutMs
                sock.tcpNoDelay = true

                socket = sock
                input = DataInputStream(sock.getInputStream())
                output = sock.getOutputStream()

                // Send CNXN
                val identity = "host::features=shell_v2,cmd\u0000".toByteArray(Charsets.UTF_8)
                sendPacket(CMD_CNXN, PROTOCOL_VERSION, MAX_PAYLOAD, identity)

                var sentSignature = false
                var sentPublicKey = false

                while (true) {
                    val msg = readPacket()
                    when (msg.command) {
                        CMD_CNXN -> {
                            maxData = msg.arg1.coerceAtLeast(1024)
                            sock.soTimeout = 20000
                            isConnected = true
                            connectedHost = host
                            connectedPort = port
                            return@withLock Result.success(Unit)
                        }

                        CMD_AUTH -> {
                            if (msg.arg0 == AUTH_TYPE_TOKEN) {
                                if (!sentSignature) {
                                    val sig = crypto.signToken(msg.payload)
                                    sendPacket(CMD_AUTH, AUTH_TYPE_SIGNATURE, 0, sig)
                                    sentSignature = true
                                } else if (!sentPublicKey) {
                                    onAwaitingAuth?.invoke()
                                    val pubKey = crypto.getAdbPublicKeyPayload()
                                    sendPacket(CMD_AUTH, AUTH_TYPE_RSAPUBLICKEY, 0, pubKey)
                                    sentPublicKey = true
                                } else {
                                    closeInternal()
                                    return@withLock Result.failure(
                                        IOException("TV rejected ADB authorization. Please allow debugging on your TV screen.")
                                    )
                                }
                            } else {
                                closeInternal()
                                return@withLock Result.failure(
                                    IOException("Unexpected ADB auth type: ${msg.arg0}")
                                )
                            }
                        }

                        else -> {
                            closeInternal()
                            return@withLock Result.failure(
                                IOException("Unexpected ADB response command: 0x${msg.command.toString(16)}")
                            )
                        }
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                Result.failure(IOException("ADB handshake ended unexpectedly"))
            } catch (e: Exception) {
                closeInternal()
                val hint = if (e.message?.contains("timed out", ignoreCase = true) == true) {
                    "Connection timed out. Check TV IP and make sure Network/USB Debugging is ON (and accept the popup on TV)."
                } else {
                    e.message ?: "Unable to connect to TV"
                }
                Result.failure(IOException(hint, e))
            }
        }
    }

    /**
     * Executes a shell command on the connected TV and returns combined output.
     */
    suspend fun shell(command: String): Result<String> = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            if (!isConnected || socket?.isConnected != true) {
                return@withContext Result.failure(IOException("Not connected to any TV"))
            }
            try {
                val localId = localIdCounter.getAndIncrement()
                val dest = "shell:$command\u0000".toByteArray(Charsets.UTF_8)
                sendPacket(CMD_OPEN, localId, 0, dest)

                val outBuffer = ByteArrayOutputStream()
                var remoteId = 0

                while (true) {
                    val msg = readPacket()
                    when (msg.command) {
                        CMD_OKAY -> {
                            if (msg.arg1 == localId) {
                                remoteId = msg.arg0
                            }
                        }

                        CMD_WRTE -> {
                            if (msg.arg1 == localId) {
                                if (remoteId == 0) remoteId = msg.arg0
                                if (msg.payload.isNotEmpty()) {
                                    outBuffer.write(msg.payload)
                                }
                                sendPacket(CMD_OKAY, localId, remoteId, ByteArray(0))
                            }
                        }

                        CMD_CLSE -> {
                            if (msg.arg1 == localId || msg.arg0 == remoteId) {
                                sendPacket(CMD_CLSE, localId, if (remoteId != 0) remoteId else msg.arg0, ByteArray(0))
                                break
                            }
                        }

                        else -> {
                            // Ignore unrelated control packets
                        }
                    }
                }
                Result.success(outBuffer.toString("UTF-8").trim())
            } catch (e: Exception) {
                isConnected = false
                closeInternal()
                Result.failure(IOException("TV command failed: ${e.message}", e))
            }
        }
    }

    fun disconnect() {
        closeInternal()
    }

    private fun closeInternal() {
        isConnected = false
        connectedHost = null
        try {
            input?.close()
        } catch (_: Exception) {}
        try {
            output?.close()
        } catch (_: Exception) {}
        try {
            socket?.close()
        } catch (_: Exception) {}
        input = null
        output = null
        socket = null
    }

    private fun sendPacket(command: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        val out = output ?: throw IOException("Socket not open")
        var checksum = 0
        for (b in payload) {
            checksum += (b.toInt() and 0xFF)
        }
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
        header.putInt(command)
        header.putInt(arg0)
        header.putInt(arg1)
        header.putInt(payload.size)
        header.putInt(checksum)
        header.putInt(command.inv())
        out.write(header.array())
        if (payload.isNotEmpty()) {
            out.write(payload)
        }
        out.flush()
    }

    private fun readPacket(): AdbMessage {
        val inp = input ?: throw IOException("Socket not open")
        val headerBytes = ByteArray(24)
        inp.readFully(headerBytes)
        val header = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val command = header.int
        val arg0 = header.int
        val arg1 = header.int
        val dataLength = header.int
        header.int // checksum
        header.int // magic

        val payload = if (dataLength > 0) {
            if (dataLength > 1024 * 1024) {
                throw IOException("ADB packet too large: $dataLength bytes")
            }
            ByteArray(dataLength).also { inp.readFully(it) }
        } else {
            ByteArray(0)
        }
        return AdbMessage(command, arg0, arg1, payload)
    }

    companion object {
        private const val PROTOCOL_VERSION = 0x01000000
        private const val MAX_PAYLOAD = 4096

        private const val CMD_CNXN = 0x4e584e43 // "CNXN"
        private const val CMD_AUTH = 0x48545541 // "AUTH"
        private const val CMD_OPEN = 0x4e45504f // "OPEN"
        private const val CMD_OKAY = 0x59414b4f // "OKAY"
        private const val CMD_CLSE = 0x45534c43 // "CLSE"
        private const val CMD_WRTE = 0x45545257 // "WRTE"

        private const val AUTH_TYPE_TOKEN = 1
        private const val AUTH_TYPE_SIGNATURE = 2
        private const val AUTH_TYPE_RSAPUBLICKEY = 3
    }
}
