package com.acoustix
import android.annotation.SuppressLint
import android.media.*
import android.os.SystemClock
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.concurrent.LinkedBlockingQueue
import kotlin.concurrent.thread

object Modem {
    init { System.loadLibrary("acoustix") }
    external fun init()
    external fun encode(data: ByteArray, protocol: Int): ByteArray
    external fun decode(pcm: ByteArray, length: Int): ByteArray?
}

const val MAX_TEXT = 98 // 126 minus GCM nonce and tag

/** Half duplex: one thread either records or plays, so it never hears itself. */
class AudioLink(private val log: (String) -> Unit) {
    @Volatile var level: (Int) -> Unit = {}
    private var reads = 0
    private val random = SecureRandom()
    private val device = random.nextInt()
    private val session = random.nextInt().toShort()
    private var seq = 0
    private val outbox = LinkedBlockingQueue<Pair<String?, Int>>() // null text = discover
    @Volatile private var running = false
    @Volatile private var confirmed = false
    @Volatile private var current: Pairing? = null
    fun secret() = if (confirmed) current?.derive("file") else null
    private var worker: Thread? = null

    fun discover(protocol: Int) { if (running) outbox.add(null to protocol) else log("Tap Listen first") }
    fun confirm() { if (current == null) return log("Not paired"); confirmed = true; log("Code confirmed on this phone") }
    fun send(text: String, protocol: Int) {
        if (!running || !confirmed) return log("Pair and confirm the code first")
        if (text.toByteArray().size > MAX_TEXT) return log("Too long (max $MAX_TEXT bytes)")
        outbox.add(text to protocol)
    }
    fun stop() { running = false; confirmed = false; outbox.clear() }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        if (worker?.isAlive == true) return log("Still stopping, try again")
        running = true
        current = null
        worker = thread {
            var recorder: AudioRecord? = null
            try {
                Modem.init()
                val min = AudioRecord.getMinBufferSize(48000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                val r = AudioRecord(MediaRecorder.AudioSource.UNPROCESSED, 48000, AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 16384))
                recorder = r
                check(r.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
                r.startRecording()
                log("Listening")
                val pairing = Pairing()
                var peer: Pair<Int, Short>? = null
                var pending: Packet? = null
                var protocol = 1
                var tries = 0
                var sentAt = 0L
                var deadline = 0L
                val seen = HashSet<Short>()
                val buffer = ByteArray(2048)
                fun packet(type: Byte, n: Short, payload: ByteArray = ByteArray(0)) = Packet(type, device, session, n, payload)
                fun paired(p: Packet) {
                    val code = pairing.accept(p.payload.copyOfRange(4, p.payload.size))
                    peer = p.device to p.session
                    current = pairing
                    log("Pairing code: $code\nSame on both phones? Tap Confirm on both.")
                }
                fun hello(type: Byte, to: Int) = packet(type, 0, ByteBuffer.allocate(4).putInt(to).array() + pairing.publicKey)
                while (running) {
                    if (pending == null) outbox.poll()?.let { (text, mode) ->
                        protocol = mode; tries = 0
                        if (text != null) pending = pairing.seal(packet(Packet.TEXT, (++seq).toShort()), text.toByteArray())
                        else if (peer == null) pending = hello(Packet.HELLO, 0)
                        else log("Already paired; Stop to reset")
                    }
                    pending?.let { p ->
                        if (SystemClock.elapsedRealtime() > deadline) {
                            if (tries == 3) { log("FAILED: no reply"); pending = null; deadline = 0 }
                            else {
                                tries++
                                sentAt = SystemClock.elapsedRealtime()
                                log(if (p.type == Packet.HELLO) "Discovering, try $tries" else "TX seq=${p.seq} try=$tries")
                                play(r, p, protocol)
                                deadline = SystemClock.elapsedRealtime() + if (p.type == Packet.HELLO) 14000 else 7000
                            }
                        }
                    }
                    val n = r.read(buffer, 0, buffer.size)
                    check(n >= 0) { "Recording error $n" }
                    if (++reads % 5 == 0) {
                        var peak = 0
                        for (i in 1 until n step 2) peak = maxOf(peak, kotlin.math.abs(buffer[i].toInt()))
                        level(minOf(100, peak * 100 / 127))
                    }
                    val got = Modem.decode(buffer, n)?.let(Packet::decode) ?: continue
                    if (got.device == device) continue
                    val from = got.device to got.session
                    try {
                        when (got.type) {
                            Packet.HELLO -> if (peer == null || peer == from) {
                                if (peer == null) { paired(got); pending = null; deadline = 0 }
                                Thread.sleep(300)
                                play(r, hello(Packet.REPLY, got.device), if (got.ultra) 4 else 1)
                            }
                            Packet.REPLY -> if (peer == null && pending?.type == Packet.HELLO &&
                                ByteBuffer.wrap(got.payload).int == device) {
                                paired(got); pending = null; deadline = 0
                            }
                            Packet.TEXT -> if (confirmed && from == peer) pairing.open(got)?.let {
                                if (seen.add(got.seq)) log("RX: ${String(it)}")
                                Thread.sleep(300)
                                play(r, pairing.seal(packet(Packet.ACK, got.seq), ByteArray(0)), if (got.ultra) 4 else 1)
                            }
                            Packet.ACK -> if (from == peer && pending?.type == Packet.TEXT &&
                                pending?.seq == got.seq && pairing.open(got) != null) {
                                log("Delivered seq=${got.seq} rtt=${SystemClock.elapsedRealtime() - sentAt}ms retries=${tries - 1}")
                                pending = null; deadline = 0
                            }
                        }
                    } catch (e: RuntimeException) {
                        log("Bad packet ignored")
                    } catch (e: GeneralSecurityException) {
                        log("Bad pairing packet ignored")
                    }
                }
            } catch (e: Exception) {
                log("Error: ${e.message}")
            } finally {
                recorder?.release()
                running = false
                confirmed = false
            }
        }
    }

    // Replies use the mode of the packet they answer, so an ultrasonic message gets an ultrasonic reply.
    private fun play(r: AudioRecord, p: Packet, protocol: Int) {
        val pcm = Modem.encode(p.copy(ultra = protocol == 4).encode(), protocol)
        check(pcm.isNotEmpty()) { "Encode failed" }
        r.stop()
        val track = AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build())
            .setAudioFormat(AudioFormat.Builder().setSampleRate(48000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setTransferMode(AudioTrack.MODE_STATIC).setBufferSizeInBytes(pcm.size).build()
        try {
            track.write(pcm, 0, pcm.size)
            track.play()
            Thread.sleep(pcm.size / 96L + 150) // 96 bytes per ms
        } finally {
            track.release()
            r.startRecording()
        }
    }
}
