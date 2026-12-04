package app.penaringan.converter

import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.Message
import android.os.Messenger
import android.os.ParcelFileDescriptor
import android.os.Process
import app.penaringan.office.OfficeProtocol as Protocol
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors

class ConversionService : Service() {
    private val receiver = Messenger(Handler(Looper.getMainLooper(), ::receive))
    private var active: Job? = null
    private val timeout = Runnable { if (active != null) shutdown() }

    override fun onBind(intent: Intent): IBinder {
        markBound()
        return receiver.binder
    }

    override fun onUnbind(intent: Intent?): Boolean {
        if (boundService === this) boundService = null
        if (active != null) shutdown()
        else if (boundService == null) main.postDelayed(stopWhenIdle, 350)
        return true
    }

    override fun onRebind(intent: Intent?) = markBound()

    private fun markBound() {
        boundService = this
        main.removeCallbacks(stopWhenIdle)
    }

    private fun receive(message: Message): Boolean {
        val reply = message.replyTo ?: return true
        if (packageManager.checkSignatures(Process.myUid(), message.sendingUid) != PackageManager.SIGNATURE_MATCH) {
            return true
        }
        if (message.what == Protocol.CANCEL) {
            if (active?.reply?.binder == reply.binder) shutdown()
            return true
        }
        if (message.what != Protocol.CONVERT) return true
        val input = message.data.fileDescriptor(Protocol.INPUT)
        val output = message.data.fileDescriptor(Protocol.OUTPUT)
        val format = message.data.getString(Protocol.FORMAT)
        val error = when {
            message.arg1 != Protocol.VERSION -> Protocol.UNSUPPORTED
            active != null -> Protocol.BUSY
            input == null || output == null || (format != "ppt" && format != "pptx") -> Protocol.INVALID_DOCUMENT
            else -> null
        }
        if (error != null || input == null || output == null || format == null) {
            runCatching { input?.close() }
            runCatching { output?.close() }
            reply.sendResult(error ?: Protocol.INVALID_DOCUMENT)
            return true
        }
        val directory = cacheDir.resolve("slides")
        directory.deleteRecursively()
        if (!directory.mkdirs()) {
            input.close()
            output.close()
            reply.sendResult(Protocol.ENGINE_UNAVAILABLE)
            return true
        }
        val job = Job(reply, directory)
        active = job
        main.postDelayed(timeout, Protocol.TIMEOUT_MS)
        worker.execute {
            val code = convert(directory, format, input, output)
            directory.deleteRecursively()
            main.post {
                if (active === job) {
                    active = null
                    main.removeCallbacks(timeout)
                    reply.sendResult(code)
                }
            }
        }
        return true
    }

    private fun convert(directory: File, format: String, input: ParcelFileDescriptor, output: ParcelFileDescriptor): Int {
        try {
            val source = directory.resolve("slide.$format")
            val result = directory.resolve("slide.pdf")
            ParcelFileDescriptor.AutoCloseInputStream(input).use { stream ->
                source.outputStream().use { stream.copyBounded(it, Protocol.INPUT_LIMIT, Protocol.INVALID_DOCUMENT) }
            }
            OfficeEngine(this).convert(source, result)
            if (result.length() <= 0) return Protocol.INVALID_DOCUMENT
            if (result.length() > Protocol.OUTPUT_LIMIT) return Protocol.OUTPUT_TOO_LARGE
            ParcelFileDescriptor.AutoCloseOutputStream(output).use { stream ->
                result.inputStream().use { it.copyBounded(stream, Protocol.OUTPUT_LIMIT, Protocol.OUTPUT_TOO_LARGE) }
            }
            return 0
        } catch (failure: LimitExceeded) {
            return failure.code
        } catch (_: LinkageError) {
            return Protocol.ENGINE_UNAVAILABLE
        } catch (_: Exception) {
            return Protocol.INVALID_DOCUMENT
        } finally {
            runCatching { input.close() }
            runCatching { output.close() }
        }
    }

    private fun shutdown() {
        // This service always runs in :conversion. Stopping it interrupts native work too.
        active?.directory?.deleteRecursively()
        Process.killProcess(Process.myPid())
    }

    private fun Messenger.sendResult(error: Int) {
        val message = Message.obtain(null, if (error == 0) Protocol.SUCCEEDED else Protocol.FAILED)
        if (error != 0) message.data.putInt(Protocol.ERROR, error)
        runCatching { send(message) }
    }

    private fun Bundle.fileDescriptor(key: String): ParcelFileDescriptor? =
        if (Build.VERSION.SDK_INT >= 33) getParcelable(key, ParcelFileDescriptor::class.java)
        else @Suppress("DEPRECATION") getParcelable(key)

    private fun InputStream.copyBounded(output: OutputStream, limit: Long, error: Int) {
        val buffer = ByteArray(32 * 1024)
        var total = 0L
        while (true) {
            val count = read(buffer)
            if (count < 0) return
            total += count
            if (total > limit) throw LimitExceeded(error)
            output.write(buffer, 0, count)
        }
    }

    private data class Job(val reply: Messenger, val directory: File)
    private class LimitExceeded(val code: Int) : Exception()

    companion object {
        // Android can recreate a bound service while the same native process is still idle.
        private val main = Handler(Looper.getMainLooper())
        private val worker = Executors.newSingleThreadExecutor()
        private var boundService: ConversionService? = null
        private val stopWhenIdle = Runnable {
            if (boundService == null) Process.killProcess(Process.myPid())
        }
    }
}
