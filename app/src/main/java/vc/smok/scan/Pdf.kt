package vc.smok.scan

import android.content.Context
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.JPEGFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.RenderingMode
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Builds a searchable PDF: each page is the scanned JPEG (embedded as-is, no re-encoding) with an
 * invisible text layer from on-device ML Kit OCR placed over the matching lines.
 */
object Pdf {
    private const val PAGE_WIDTH = 595.28f // A4 width in points; height follows the page's aspect ratio

    suspend fun build(ctx: Context, store: Store, doc: Doc, out: File, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        val recognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        try {
            PDDocument().use { pdf ->
                val font = ctx.assets.open("NotoSans-Regular.ttf").use { PDType0Font.load(pdf, it) }
                doc.pages.forEachIndexed { i, page ->
                    progress(i)
                    val file = store.file(doc, page.file)
                    val bmp = BitmapFactory.decodeFile(file.path)
                    val text = recognizer.process(InputImage.fromBitmap(bmp, 0)).await()
                    val scale = PAGE_WIDTH / bmp.width
                    val height = bmp.height * scale
                    bmp.recycle()

                    val pdPage = PDPage(PDRectangle(PAGE_WIDTH, height))
                    pdf.addPage(pdPage)
                    val image = file.inputStream().use { JPEGFactory.createFromStream(pdf, it) }
                    PDPageContentStream(pdf, pdPage).use { cs ->
                        cs.drawImage(image, 0f, 0f, PAGE_WIDTH, height)
                        cs.beginText()
                        cs.setRenderingMode(RenderingMode.NEITHER)
                        for (line in text.textBlocks.flatMap { it.lines }) {
                            val box = line.boundingBox ?: continue
                            val s = printable(font, line.text)
                            if (s.isBlank()) continue
                            val size = box.height() * scale
                            val natural = font.getStringWidth(s) / 1000f * size
                            if (size <= 0f || natural <= 0f) continue
                            // Stretch each line to its box so selections line up with the printed text.
                            cs.setFont(font, size)
                            cs.setHorizontalScaling(box.width() * scale / natural * 100f)
                            cs.setTextMatrix(Matrix.getTranslateInstance(box.left * scale, height - box.bottom * scale + size * 0.2f))
                            cs.showText(s)
                        }
                        cs.endText()
                    }
                }
                pdf.save(out)
            }
        } finally {
            recognizer.close()
        }
    }

    /** Drops characters the font has no glyph for; PDFBox throws on them otherwise. */
    private fun printable(font: PDType0Font, text: String) = buildString {
        for (c in text) if (runCatching { font.encode(c.toString()) }.isSuccess) append(c)
    }
}
