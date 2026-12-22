package com.example.muxmaster.cast

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import javax.security.auth.x500.X500Principal

/** Küçük protobuf yazıcı/okuyucu (yalnızca varint ve uzunluklu alanlar). */
internal class Pb {
    private val out = ByteArrayOutputStream()
    private fun raw(v: Long) {
        var x = v
        while (x and 0x7FL.inv() != 0L) {
            out.write(((x and 0x7F) or 0x80).toInt())
            x = x ushr 7
        }
        out.write(x.toInt())
    }
    fun int(field: Int, v: Int): Pb { raw((field shl 3).toLong()); raw(v.toLong()); return this }
    fun bytes(field: Int, v: ByteArray): Pb {
        raw(((field shl 3) or 2).toLong()); raw(v.size.toLong()); out.write(v, 0, v.size); return this
    }
    fun str(field: Int, v: String) = bytes(field, v.toByteArray(Charsets.UTF_8))
    fun msg(field: Int, v: Pb) = bytes(field, v.build())
    fun build(): ByteArray = out.toByteArray()

    companion object {
        /** alan no -> Long (varint) ya da ByteArray */
        fun parse(b: ByteArray): Map<Int, Any> {
            val map = HashMap<Int, Any>()
            var i = 0
            fun varint(): Long {
                var r = 0L
                var shift = 0
                while (i < b.size) {
                    val c = b[i++].toInt()
                    r = r or ((c and 0x7F).toLong() shl shift)
                    if (c and 0x80 == 0) break
                    shift += 7
                }
                return r
            }
            while (i < b.size) {
                val key = varint().toInt()
                when (key and 7) {
                    0 -> map[key shr 3] = varint()
                    2 -> {
                        val n = varint().toInt()
                        map[key shr 3] = b.copyOfRange(i, i + n)
                        i += n
                    }
                    5 -> i += 4
                    1 -> i += 8
                    else -> return map
                }
            }
            return map
        }
    }
}

private fun Map<Int, Any>.sub(field: Int) = (this[field] as? ByteArray)?.let { Pb.parse(it) }
private fun Map<Int, Any>.num(field: Int) = (this[field] as? Long)?.toInt() ?: 0

/**
 * Android TV / Google TV uzaktan kumanda protokolü v2 (Google Home'un kullandığı).
 * 6467: PIN ile eşleştirme, 6466: tuş gönderme. Tüm çağrılar arka plan iş parçacığında yapılmalıdır.
 */
class AtvRemote(context: Context) {
    private val prefs = context.getSharedPreferences("atv_remote", Context.MODE_PRIVATE)
    private var socket: SSLSocket? = null
    private var pairing: SSLSocket? = null
    private var imeCounter = 0
    private var fieldCounter = 0
    private var hasImeCounter = false
    private var hasFieldCounter = false

    /** TV'de yazı alanı açıldığında (mevcut metin, alan etiketi) ile çağrılır. */
    @Volatile
    var onTextFocus: ((String, String) -> Unit)? = null

    @Volatile
    var connected = false
        private set

    fun isPaired(host: String) = prefs.contains(host)

    private fun keyStore(): KeyStore {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (!ks.containsAlias(ALIAS)) {
            val spec = KeyGenParameterSpec.Builder(
                ALIAS, KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(2048)
                .setCertificateSubject(X500Principal("CN=atvremote"))
                .setDigests(
                    KeyProperties.DIGEST_NONE, KeyProperties.DIGEST_SHA256,
                    KeyProperties.DIGEST_SHA384, KeyProperties.DIGEST_SHA512
                )
                .setSignaturePaddings(
                    KeyProperties.SIGNATURE_PADDING_RSA_PKCS1, KeyProperties.SIGNATURE_PADDING_RSA_PSS
                )
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(false)
                .build()
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, "AndroidKeyStore")
                .apply { initialize(spec) }
                .generateKeyPair()
        }
        return ks
    }

    private fun open(host: String, port: Int): SSLSocket {
        val kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        kmf.init(keyStore(), null)
        // TV sertifikası kendinden imzalıdır; güven, PIN eşleştirmesi ve saklanan parmak iziyle sağlanır.
        val trust = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
            override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
        }
        val ssl = SSLContext.getInstance("TLS").apply { init(kmf.keyManagers, arrayOf(trust), null) }
        val s = ssl.socketFactory.createSocket() as SSLSocket
        s.connect(InetSocketAddress(host, port), 5000)
        s.soTimeout = 8000
        s.startHandshake()
        return s
    }

    private fun serverCert(s: SSLSocket) = s.session.peerCertificates[0] as X509Certificate

    private fun fingerprint(c: X509Certificate) =
        MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString("") { "%02x".format(it) }

    private fun send(s: SSLSocket, body: ByteArray) {
        val out = ByteArrayOutputStream()
        var n = body.size
        while (n >= 0x80) {
            out.write((n and 0x7F) or 0x80)
            n = n ushr 7
        }
        out.write(n)
        out.write(body)
        val stream: OutputStream = s.outputStream
        synchronized(stream) {
            stream.write(out.toByteArray())
            stream.flush()
        }
    }

    private fun receive(input: DataInputStream): Map<Int, Any> {
        var n = 0
        var shift = 0
        while (true) {
            val c = input.read()
            if (c < 0) throw EOFException()
            n = n or ((c and 0x7F) shl shift)
            if (c and 0x80 == 0) break
            shift += 7
        }
        check(n in 0..65536)
        val b = ByteArray(n)
        input.readFully(b)
        return Pb.parse(b)
    }

    private fun outer(field: Int, body: Pb) = Pb().int(1, 2).int(2, 200).msg(field, body).build()

    private fun exchange(s: SSLSocket, request: ByteArray): Map<Int, Any> {
        send(s, request)
        val reply = receive(DataInputStream(s.inputStream))
        check(reply.num(2) == 200) { "TV hata kodu: ${reply.num(2)}" }
        return reply
    }

    /** TV ekranında 6 haneli kod gösterir. */
    fun startPairing(host: String) {
        close()
        val s = open(host, 6467)
        pairing = s
        val hex = Pb().int(1, 3).int(2, 6)
        exchange(s, outer(10, Pb().str(1, "atvremote").str(2, "MuxMaster")))
        exchange(s, outer(20, Pb().msg(1, hex).int(3, 1)))
        exchange(s, outer(30, Pb().msg(1, hex).int(2, 1)))
    }

    fun finishPairing(host: String, code: String) {
        val s = checkNotNull(pairing) { "Eşleştirme başlatılmadı" }
        val bytes = code.trim().chunked(2).map { it.toInt(16).toByte() }.toByteArray()
        require(bytes.size == 3) { "Kod 6 haneli olmalı" }
        val client = keyStore().getCertificate(ALIAS).publicKey as RSAPublicKey
        val server = serverCert(s).publicKey as RSAPublicKey
        val sha = MessageDigest.getInstance("SHA-256")
        for (n in listOf(client.modulus, client.publicExponent, server.modulus, server.publicExponent)) {
            val raw = n.toByteArray()
            sha.update(if (raw.size > 1 && raw[0] == 0.toByte()) raw.copyOfRange(1, raw.size) else raw)
        }
        sha.update(bytes, 1, 2)
        val secret = sha.digest()
        require(secret[0] == bytes[0]) { "Kod yanlış" }
        exchange(s, outer(40, Pb().bytes(1, secret)))
        prefs.edit().putString(host, fingerprint(serverCert(s))).apply()
        s.close()
        pairing = null
    }

    fun connect(host: String, onClosed: () -> Unit) {
        close()
        val s = open(host, 6466)
        if (fingerprint(serverCert(s)) != prefs.getString(host, null)) {
            s.close()
            error("TV kimliği değişmiş, yeniden eşleştirin")
        }
        // TV düzenli ping gönderir; 20 sn sessizlik bağlantı koptu demektir
        s.soTimeout = 20_000
        socket = s
        val input = DataInputStream(s.inputStream)
        fun handle(m: Map<Int, Any>) {
            val features = 615 // PING, KEY, IME, POWER, VOLUME, APP_LINK
            m.sub(1)?.let { cfg ->
                val info = Pb().int(3, 1).str(4, "1").str(5, "atvremote").str(6, "1.0.0")
                send(s, Pb().msg(1, Pb().int(1, features and cfg.num(1)).msg(2, info)).build())
            }
            if (m.containsKey(2)) {
                send(s, Pb().msg(2, Pb().int(1, features)).build())
                connected = true
            }
            m.sub(8)?.let { send(s, Pb().msg(9, Pb().int(1, it.num(1))).build()) }
            fun focus(status: Map<Int, Any>) {
                val value = (status[2] as? ByteArray)?.toString(Charsets.UTF_8).orEmpty()
                val label = (status[6] as? ByteArray)?.toString(Charsets.UTF_8).orEmpty()
                onTextFocus?.invoke(value, label)
            }
            m.sub(20)?.let {
                imeCounter = it.sub(1)?.num(1) ?: 0
                val status = it.sub(2)
                fieldCounter = status?.num(1) ?: 0
                hasImeCounter = imeCounter != 0
                hasFieldCounter = fieldCounter != 0
                if (status != null && status[6] != null) focus(status)
            }
            m.sub(22)?.sub(2)?.let {
                fieldCounter = it.num(1)
                hasFieldCounter = true
                focus(it)
            }
            m.sub(21)?.let {
                if (!hasImeCounter) imeCounter = it.num(1)
                if (!hasFieldCounter) fieldCounter = it.num(2)
            }
        }
        while (!connected) handle(receive(input))
        Thread {
            runCatching { while (true) handle(receive(input)) }
            if (socket === s) {
                connected = false
                onClosed()
            }
        }.apply { isDaemon = true }.start()
    }

    /** [code]: android.view.KeyEvent tuş kodu. */
    fun key(code: Int) {
        val s = checkNotNull(socket)
        send(s, Pb().msg(10, Pb().int(1, code).int(2, 3)).build())
    }

    /** TV'de açık olan yazı alanına metin ekler. */
    fun text(value: String) {
        val s = checkNotNull(socket)
        val ime = Pb().int(1, value.length).int(2, value.length).str(3, value)
        val edit = Pb().int(1, 1).msg(2, ime)
        send(s, Pb().msg(21, Pb().int(1, imeCounter).int(2, fieldCounter).msg(3, edit)).build())
    }

    fun close() {
        connected = false
        val old = listOfNotNull(socket, pairing)
        socket = null
        pairing = null
        old.forEach { runCatching { it.close() } }
    }

    private companion object {
        const val ALIAS = "muxmaster_atv_remote"
    }
}
