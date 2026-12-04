package app.penaringan

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.os.SystemClock
import app.penaringan.office.OfficeProtocol as Protocol
import java.io.File
import java.io.IOException
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

internal class SlideConversion(private val context: Context) {
    fun isAvailable(): Boolean =
        context.packageManager.checkSignatures(context.packageName, Protocol.PACKAGE) == PackageManager.SIGNATURE_MATCH

    fun convert(source: File, format: String, output: File, cancelled: () -> Boolean) {
        if (!isAvailable()) throw IOException("Pasang Konverter PenaRingan untuk mengimpor slide dengan layout.")
        val session = Session()
        val target = Intent().setClassName(Protocol.PACKAGE, Protocol.SERVICE)
        if (!context.bindService(target, session, Context.BIND_AUTO_CREATE)) {
            throw IOException("Konverter tidak bisa dibuka. Pasang versi yang sesuai.")
        }
        try {
            val link = session.connection.await(15_000, cancelled, "Konverter tidak merespons.")
            if (link.service == null) throw IOException("Konverter terputus. Coba buka file lagi.")
            ParcelFileDescriptor.open(source, ParcelFileDescriptor.MODE_READ_ONLY).use { input ->
                ParcelFileDescriptor.open(
                    output, ParcelFileDescriptor.MODE_CREATE or ParcelFileDescriptor.MODE_WRITE_ONLY or
                        ParcelFileDescriptor.MODE_TRUNCATE,
                ).use { result ->
                    val request = Message.obtain(null, Protocol.CONVERT, Protocol.VERSION, 0).apply {
                        replyTo = session.reply
                        data = Bundle().apply {
                            putParcelable(Protocol.INPUT, input)
                            putParcelable(Protocol.OUTPUT, result)
                            putString(Protocol.FORMAT, format)
                        }
                    }
                    try {
                        link.service.send(request)
                        val error = session.result.await(Protocol.TIMEOUT_MS, cancelled, "Waktu konversi habis.")
                        if (error != 0) throw IOException(errorMessage(error))
                        if (output.length() !in 1..Protocol.OUTPUT_LIMIT) throw IOException("PDF hasil konversi tidak valid.")
                    } catch (failure: Exception) {
                        runCatching {
                            link.service.send(Message.obtain(null, Protocol.CANCEL).apply { replyTo = session.reply })
                        }
                        if (failure is RemoteException) throw IOException("Konverter terputus.", failure)
                        throw failure
                    }
                }
            }
        } finally {
            context.unbindService(session)
        }
    }

    private fun errorMessage(error: Int) = when (error) {
        Protocol.UNSUPPORTED -> "Versi konverter tidak cocok. Perbarui Konverter PenaRingan."
        Protocol.BUSY -> "Konverter sedang bekerja. Coba lagi sebentar."
        Protocol.INVALID_DOCUMENT -> "Slide tidak dapat dibuka. Periksa apakah file rusak atau terkunci."
        Protocol.OUTPUT_TOO_LARGE -> "PDF hasil konversi melebihi 64 MB."
        Protocol.ENGINE_UNAVAILABLE -> "Mesin konversi belum tersedia untuk perangkat ini."
        else -> "Konverter berhenti sebelum selesai."
    }

    private fun <T> LinkedBlockingQueue<T>.await(timeout: Long, cancelled: () -> Boolean, detail: String): T {
        val deadline = SystemClock.elapsedRealtime() + timeout
        while (SystemClock.elapsedRealtime() < deadline) {
            if (cancelled()) throw CancellationException()
            poll(100, TimeUnit.MILLISECONDS)?.let { return it }
        }
        throw IOException(detail)
    }

    private data class Connection(val service: Messenger?)

    private class Session : ServiceConnection {
        val connection = LinkedBlockingQueue<Connection>()
        val result = LinkedBlockingQueue<Int>()
        val reply = Messenger(Handler(Looper.getMainLooper()) { message ->
            when (message.what) {
                Protocol.SUCCEEDED -> result.offer(0)
                Protocol.FAILED -> result.offer(message.data.getInt(Protocol.ERROR, Protocol.INVALID_DOCUMENT))
            }
            true
        })

        override fun onServiceConnected(name: ComponentName, service: IBinder) {
            connection.offer(Connection(Messenger(service)))
        }
        override fun onServiceDisconnected(name: ComponentName) = disconnected()
        override fun onBindingDied(name: ComponentName) = disconnected()
        override fun onNullBinding(name: ComponentName) = disconnected()

        private fun disconnected() {
            connection.offer(Connection(null))
            result.offer(-1)
        }
    }
}
