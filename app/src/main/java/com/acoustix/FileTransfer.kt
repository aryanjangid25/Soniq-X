package com.acoustix
import java.io.*
import java.net.Socket
import java.security.*
import javax.crypto.Cipher
import javax.crypto.spec.*

/** TCP handles ordering and retransmission; this adds encryption, resume and SHA-256. */
class FileTransfer(key: ByteArray, socket: Socket) {
    private val k = SecretKeySpec(key, "AES")
    private val input = DataInputStream(BufferedInputStream(socket.getInputStream()))
    private val output = DataOutputStream(BufferedOutputStream(socket.getOutputStream()))
    private var challenge = ByteArray(16)
    private var sent = 0L
    private var received = 0L

    private fun crypt(mode: Int, nonce: ByteArray, dir: Int, n: Long, data: ByteArray) = Cipher.getInstance("AES/GCM/NoPadding").run {
        init(mode, k, GCMParameterSpec(128, nonce))
        updateAAD(challenge); updateAAD("$dir:$n".toByteArray())
        doFinal(data)
    }
    private fun write(dir: Int, data: ByteArray) {
        val nonce = ByteArray(12).also { SecureRandom().nextBytes(it) }
        val body = crypt(Cipher.ENCRYPT_MODE, nonce, dir, sent++, data)
        output.writeInt(body.size); output.write(nonce); output.write(body); output.flush()
    }
    private fun read(dir: Int): ByteArray {
        val size = input.readInt()
        require(size in 16..70000) { "Bad frame" }
        val nonce = ByteArray(12).also { input.readFully(it) }
        val body = ByteArray(size).also { input.readFully(it) }
        return crypt(Cipher.DECRYPT_MODE, nonce, dir, received++, body)
    }

    fun send(file: File, name: String, progress: (Long, Long) -> Unit): Boolean {
        input.readFully(challenge)
        val meta = ByteArrayOutputStream()
        DataOutputStream(meta).apply { writeUTF(name.take(100)); writeLong(file.length()); write(sha(file)) }
        write(0, meta.toByteArray())
        var done = String(read(1)).toLong()
        RandomAccessFile(file, "r").use { f ->
            f.seek(done)
            val buffer = ByteArray(65536)
            while (done < file.length()) {
                val n = f.read(buffer)
                write(0, buffer.copyOf(n)); done += n; progress(done, file.length())
            }
        }
        return String(read(1)) == "OK"
    }

    fun receive(dir: File, progress: (Long, Long) -> Unit): Pair<File, String> {
        SecureRandom().nextBytes(challenge); output.write(challenge); output.flush()
        val meta = DataInputStream(read(0).inputStream())
        val name = meta.readUTF().replace(Regex("[/\\\\]"), "_")
        val size = meta.readLong()
        val hash = ByteArray(32).also { meta.readFully(it) }
        val part = File(dir, hash.joinToString("") { "%02x".format(it) } + ".part")
        if (part.length() > size) part.delete()
        require(size >= 0 && dir.usableSpace > size - part.length()) { "Not enough space" }
        var done = part.length()
        write(1, done.toString().toByteArray())
        FileOutputStream(part, true).use { f ->
            while (done < size) {
                val chunk = read(0)
                require(done + chunk.size <= size) { "Too much data" }
                f.write(chunk); done += chunk.size; progress(done, size)
            }
        }
        val ok = sha(part).contentEquals(hash)
        write(1, (if (ok) "OK" else "BAD").toByteArray())
        if (!ok) { part.delete(); error("SHA-256 mismatch") }
        return part to name
    }

    private fun sha(f: File): ByteArray {
        val d = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { s -> val b = ByteArray(65536); while (true) { val n = s.read(b); if (n < 0) break; d.update(b, 0, n) } }
        return d.digest()
    }
}
