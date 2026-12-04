package app.penaringan.converter

import android.content.Context
import android.net.Uri
import org.libreoffice.kit.Document
import org.libreoffice.kit.LibreOfficeKit
import org.libreoffice.kit.Office
import java.io.File
import java.io.IOException

/** LibreOfficeKit must only be called on the single worker of the conversion process. */
internal class OfficeEngine(private val context: Context) {
    fun convert(source: File, output: File) {
        val office = getOffice()
        val loaded = office.documentLoad(Uri.fromFile(source).toString())
            ?: throw IOException("No readable document")
        try {
            if (loaded.documentType != Document.DOCTYPE_PRESENTATION) throw IOException("Not a presentation")
            loaded.saveAs(Uri.fromFile(output).toString(), "pdf", "")
            if (!output.isFile || office.error.orEmpty().isNotEmpty()) throw IOException("PDF export failed")
        } finally {
            loaded.destroy()
        }
    }

    private fun getOffice(): Office {
        loadedOffice?.let { return it }
        val app = context.applicationContext
        val version = app.assets.open("penaringan-engine-version.txt").bufferedReader().use { it.readText().trim() }
        val marker = app.filesDir.resolve("unpacked-engine")
        if (!marker.isFile || marker.readText() != version) {
            copyAssetTree("unpack", File(app.applicationInfo.dataDir))
            marker.writeText(version)
        }
        LibreOfficeKit.initializeLibrary()
        LibreOfficeKit.putenv("SAL_LOK_OPTIONS=compact_fonts")
        LibreOfficeKit.init(app)
        val handle = LibreOfficeKit.getLibreOfficeKitHandle() ?: throw IOException("Engine initialization failed")
        return Office(handle).also { loadedOffice = it }
    }

    private fun copyAssetTree(path: String, destination: File) {
        val children = context.assets.list(path).orEmpty()
        if (children.isEmpty()) {
            context.assets.open(path).use { input -> destination.outputStream().use { input.copyTo(it) } }
            return
        }
        check(destination.isDirectory || destination.mkdirs())
        children.forEach { name -> copyAssetTree("$path/$name", destination.resolve(name)) }
    }

    companion object {
        private var loadedOffice: Office? = null
    }
}
