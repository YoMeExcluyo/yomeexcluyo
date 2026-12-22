package cl.bloqueador

import android.content.Intent
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.*
import java.util.concurrent.Executors

class BlockVpnService : VpnService() {
    private var tun: ParcelFileDescriptor? = null
    private val pool = Executors.newFixedThreadPool(8)
    private var domains = emptySet<String>()
    private var words = emptyList<String>()

    override fun onStartCommand(intent: Intent?, flags: Int, id: Int): Int {
        if (tun != null) return START_STICKY
        val lines = assets.open("domains.txt").bufferedReader().readLines()
            .map { it.trim().lowercase() }.filter { it.isNotEmpty() && !it.startsWith("#") }
        words = lines.filter { it.startsWith("*") }.map { it.drop(1) }
        domains = lines.filterNot { it.startsWith("*") }.toSet()
        val fd = Builder().setSession("Bloqueador")
            .addAddress("10.111.222.1", 32)
            .addDnsServer("10.111.222.2")
            .addRoute("10.111.222.2", 32)
            .allowFamily(OsConstants.AF_INET6)
            .setBlocking(true)
            .establish() ?: return START_NOT_STICKY
        tun = fd
        Thread { read(fd) }.start()
        return START_STICKY
    }

    private fun read(fd: ParcelFileDescriptor) {
        val input = FileInputStream(fd.fileDescriptor)
        val output = FileOutputStream(fd.fileDescriptor)
        val buffer = ByteArray(32767)
        try {
            while (true) {
                val n = input.read(buffer)
                if (n <= 0) continue
                val packet = buffer.copyOf(n)
                pool.execute { runCatching { handle(packet, output) } }
            }
        } catch (_: Exception) { }
    }

    private fun handle(p: ByteArray, out: FileOutputStream) {
        if (p[0].toInt() shr 4 != 4 || p[9].toInt() != 17) return
        val ip = (p[0].toInt() and 15) * 4
        if (word(p, ip + 2) != 53) return
        val query = p.copyOfRange(ip + 8, p.size)
        var i = 12
        val labels = mutableListOf<String>()
        while (query[i].toInt() != 0) {
            val len = query[i].toInt() and 255
            labels.add(String(query, i + 1, len))
            i += len + 1
        }
        val name = labels.joinToString(".").lowercase()
        val answer = if (blocked(name)) {
            query.copyOf(i + 5).also {
                it[2] = 0x81.toByte(); it[3] = 0x83.toByte()
                for (k in 6..11) it[k] = 0
            }
        } else forward(query)

        val r = ByteArray(28 + answer.size)
        r[0] = 0x45; r[8] = 64; r[9] = 17
        put(r, 2, r.size)
        p.copyInto(r, 12, 16, 20)
        p.copyInto(r, 16, 12, 16)
        p.copyInto(r, 20, ip + 2, ip + 4)
        p.copyInto(r, 22, ip, ip + 2)
        put(r, 24, 8 + answer.size)
        var sum = 0
        for (k in 0 until 20 step 2) sum += word(r, k)
        while (sum > 0xffff) sum = (sum and 0xffff) + (sum shr 16)
        put(r, 10, sum.inv() and 0xffff)
        answer.copyInto(r, 28)
        synchronized(out) { out.write(r) }
    }

    private fun blocked(name: String) =
        words.any { name.contains(it) } ||
        domains.any { name == it || name.endsWith(".$it") }

    private fun forward(query: ByteArray): ByteArray = DatagramSocket().use { s ->
        protect(s)
        s.soTimeout = 5000
        s.send(DatagramPacket(query, query.size, InetAddress.getByName("1.1.1.1"), 53))
        val reply = DatagramPacket(ByteArray(4096), 4096)
        s.receive(reply)
        reply.data.copyOf(reply.length)
    }

    private fun word(b: ByteArray, i: Int) = ((b[i].toInt() and 255) shl 8) or (b[i + 1].toInt() and 255)
    private fun put(b: ByteArray, i: Int, v: Int) { b[i] = (v shr 8).toByte(); b[i + 1] = v.toByte() }

    override fun onDestroy() { tun?.close(); tun = null; pool.shutdownNow() }
}
