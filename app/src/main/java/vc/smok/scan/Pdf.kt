package vc.smok.scan

import android.content.Context
import android.graphics.BitmapFactory
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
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
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Builds a searchable PDF: each page is the scanned JPEG (embedded as-is, no re-encoding) with an
 * invisible text layer from on-device ML Kit OCR placed over the matching lines.
 */
object Pdf {
    /** Bump when the output changes, so PDFs cached by an older version are rebuilt. */
    const val VERSION = 2

    // A4 width in points, portrait or landscape to match the page; height follows its aspect ratio.
    private const val A4_SHORT = 595.28f
    private const val A4_LONG = 841.89f

    suspend fun build(ctx: Context, store: Store, doc: Doc, out: File, progress: (Int) -> Unit) = withContext(Dispatchers.IO) {
        PDFBoxResourceLoader.init(ctx.applicationContext)
        // Only started when some page has no cached OCR yet.
        val recognizer = lazy { TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS) }
        // Page streams go to a temp file instead of the heap, so long documents don't run out of memory.
        val memory = MemoryUsageSetting.setupTempFileOnly().setTempDir(ctx.cacheDir)
        try {
            PDDocument(memory).use { pdf ->
                val font = ctx.assets.open("NotoSans-Regular.ttf").use { PDType0Font.load(pdf, it) }
                doc.pages.forEachIndexed { i, page ->
                    progress(i)
                    val file = store.file(doc, page.file)
                    val ocr = store.ocr(doc, page) ?: recognize(recognizer.value, file).also { store.saveOcr(doc, page, it) }
                    val image = file.inputStream().use { JPEGFactory.createFromStream(pdf, it) }
                    val width = if (image.width > image.height) A4_LONG else A4_SHORT
                    val scale = width / image.width
                    val height = image.height * scale

                    val pdPage = PDPage(PDRectangle(width, height))
                    pdf.addPage(pdPage)
                    PDPageContentStream(pdf, pdPage).use { cs ->
                        cs.drawImage(image, 0f, 0f, width, height)
                        cs.beginText()
                        cs.setRenderingMode(RenderingMode.NEITHER)
                        for (line in ocr.lines) placeLine(cs, font, line, scale, height)
                        cs.endText()
                    }
                }
                pdf.save(out)
            }
        } finally {
            if (recognizer.isInitialized()) recognizer.value.close()
        }
    }

    private suspend fun recognize(recognizer: TextRecognizer, file: File): Ocr {
        val bmp = BitmapFactory.decodeFile(file.path) ?: error("can't read ${file.name}")
        val text = try {
            recognizer.process(InputImage.fromBitmap(bmp, 0)).await()
        } finally {
            bmp.recycle()
        }
        return Ocr(text.textBlocks.flatMap { it.lines }.mapNotNull(::toOcrLine))
    }

    private fun toOcrLine(line: Text.Line): OcrLine? {
        val points = line.cornerPoints?.takeIf { it.size == 4 }?.flatMap { listOf(it.x.toFloat(), it.y.toFloat()) }
            ?: line.boundingBox?.let { b -> listOf(b.left, b.top, b.right, b.top, b.right, b.bottom, b.left, b.bottom).map { it.toFloat() } }
            ?: return null
        return OcrLine(line.text, points)
    }

    /**
     * Places one line as invisible text along the line's own (possibly slanted) baseline, sized to
     * its height and stretched to its length, so search hits and selections cover the printed text.
     */
    private fun placeLine(cs: PDPageContentStream, font: PDType0Font, line: OcrLine, scale: Float, pageHeight: Float) {
        val s = printable(font, line.text)
        if (s.isBlank()) return
        val c = line.corners
        // Image coordinates (y down): top-left (c0,c1), top-right (c2,c3), bottom-left (c6,c7).
        val length = hypot(c[2] - c[0], c[3] - c[1]) * scale
        val height = hypot(c[0] - c[6], c[1] - c[7]) * scale
        val natural = font.getStringWidth(s) / 1000f * height
        if (length <= 0f || height <= 0f || natural <= 0f) return
        // Flip y for PDF space, then rotate the text by the line's angle.
        val angle = -atan2(c[3] - c[1], c[2] - c[0])
        val cosA = cos(angle)
        val sinA = sin(angle)
        // Start at the bottom-left corner, lifted ~20% of the height so descenders fit inside the box.
        val lift = height * 0.2f
        val x = c[6] * scale - sinA * lift
        val y = pageHeight - c[7] * scale + cosA * lift
        cs.setFont(font, height)
        cs.setHorizontalScaling(length / natural * 100f)
        cs.setTextMatrix(Matrix(cosA, sinA, -sinA, cosA, x, y))
        cs.showText(s)
    }

    /** Drops characters the font has no glyph for; PDFBox throws on them otherwise. */
    private fun printable(font: PDType0Font, text: String) = buildString {
        for (c in text) if (runCatching { font.encode(c.toString()) }.isSuccess) append(c)
    }
}
