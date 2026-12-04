package app.penaringan

import android.graphics.Color
import android.net.Uri
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.util.UUID

class SlideConversionTest {
    @Test
    fun graphicalImportPreservesSlideOrderShapesAndEmbeddedImages() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("verifySlideImport") == "true")
        val context = instrumentation.targetContext
        assertTrue("Install the matching converter", SlideConversion(context).isAvailable())
        val database = "slide-layout-${UUID.randomUUID()}.db"
        val original = context.cacheDir.resolve("Layout-${UUID.randomUUID()}")
        try {
            ScratchStore(context, database).use { store ->
                val files = DocumentFiles(context, store)
                for (format in listOf("ppt", "pptx")) {
                    val source = original.resolveSibling("${original.name}.$format")
                    try {
                        instrumentation.context.assets.open("layout.$format").use { input ->
                            source.outputStream().use { input.copyTo(it) }
                        }
                        val imported = files.import(Uri.fromFile(source))
                        try {
                            assertEquals(2, imported.pageCount)
                            val first = files.preview(imported, 0)
                            val second = files.preview(imported, 1)
                            try {
                                assertTrue(kotlin.math.abs(720 - first.size.width) <= 2)
                                assertTrue(kotlin.math.abs(540 - first.size.height) <= 2)
                                val image = checkNotNull(first.background)
                                val banner = image.getPixel(image.width / 5, image.height / 5)
                                val photo = image.getPixel(image.width * 2 / 3, image.height * 2 / 3)
                                assertTrue("Missing blue shape in $format", Color.blue(banner) > 150 && Color.red(banner) < 70)
                                assertTrue("Missing magenta image in $format",
                                    Color.red(photo) > 170 && Color.blue(photo) > 140 && Color.green(photo) < 110)
                                val next = checkNotNull(second.background)
                                val secondBanner = next.getPixel(next.width / 5, next.height / 5)
                                assertTrue("Wrong second slide or theme in $format", Color.green(secondBanner) > 140 &&
                                    Color.red(secondBanner) < 120 && Color.blue(secondBanner) < 140)
                            } finally {
                                first.background?.recycle()
                                second.background?.recycle()
                            }
                        } finally {
                            files.delete(imported)
                        }
                    } finally {
                        source.delete()
                    }
                }
            }
        } finally {
            context.deleteDatabase(database)
        }
    }
}
