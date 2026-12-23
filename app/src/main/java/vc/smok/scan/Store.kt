package vc.smok.scan

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.io.IOException

/**
 * One scanned page. [original] is the image as it came out of the scanner; [file] is what the
 * user sees and what goes into the PDF (the original with rotation and brightness/contrast baked in).
 */
@Serializable
data class Page(
    val original: String,
    val file: String,
    val rotation: Int = 0,
    val brightness: Float = 0f,
    val contrast: Float = 1f,
)

@Serializable
data class Doc(val id: String, val name: String, val created: Long, val pages: List<Page>)

/** OCR result for one page image. [corners] holds the 4 corner points (x0, y0 … x3, y3, clockwise from top-left) in image pixels. */
@Serializable
data class OcrLine(val text: String, val corners: List<Float>)

@Serializable
data class Ocr(val lines: List<OcrLine>)

/** Each document is a folder under [root] holding doc.json, its page JPEGs and cached OCR results. */
class Store(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        root.mkdirs()
    }

    fun file(doc: Doc, name: String) = File(File(root, doc.id), name)

    fun list(): List<Doc> = root.listFiles().orEmpty()
        .mapNotNull { dir -> runCatching { json.decodeFromString<Doc>(File(dir, "doc.json").readText()) }.getOrNull() }
        .sortedByDescending { it.created }

    /**
     * Startup cleanup. Finishes a save interrupted between write and rename, and removes folders
     * left with no doc.json (an import that crashed before its first save). Folders whose doc.json
     * exists but can't be parsed are left alone rather than risk deleting someone's scans.
     */
    fun repair() {
        for (dir in root.listFiles().orEmpty()) {
            if (!dir.isDirectory || File(dir, "doc.json").exists()) continue
            val tmp = File(dir, "doc.json.tmp")
            if (tmp.exists() && runCatching { json.decodeFromString<Doc>(tmp.readText()) }.isSuccess) {
                tmp.renameTo(File(dir, "doc.json"))
            } else {
                dir.deleteRecursively()
            }
        }
    }

    fun save(doc: Doc) {
        val dir = File(root, doc.id).apply { mkdirs() }
        val tmp = File(dir, "doc.json.tmp")
        writeSynced(tmp, json.encodeToString(doc).toByteArray())
        if (!tmp.renameTo(File(dir, "doc.json"))) throw IOException("Couldn't save ${doc.name}")
        prune(doc)
    }

    fun delete(doc: Doc) = File(root, doc.id).deleteRecursively()

    fun ocr(doc: Doc, page: Page): Ocr? =
        runCatching { json.decodeFromString<Ocr>(ocrFile(doc, page).readText()) }.getOrNull()

    fun saveOcr(doc: Doc, page: Page, ocr: Ocr) = writeSynced(ocrFile(doc, page), json.encodeToString(ocr).toByteArray())

    /** Keyed by the page's image file, which never changes once written, so edits get fresh OCR automatically. */
    private fun ocrFile(doc: Doc, page: Page) = file(doc, "${page.file}.ocr.json")

    /** Removes images and OCR results no page refers to any more (after edits or page deletes). */
    private fun prune(doc: Doc) {
        val keep = doc.pages.flatMap { listOf(it.original, it.file, "${it.file}.ocr.json") }.toSet() + "doc.json"
        File(root, doc.id).listFiles().orEmpty().filter { it.name !in keep }.forEach { it.delete() }
    }

    companion object {
        /** Writes and fsyncs, so a power cut can't leave a renamed-but-empty file behind. */
        fun writeSynced(file: File, bytes: ByteArray) {
            file.outputStream().use {
                it.write(bytes)
                it.fd.sync()
            }
        }
    }
}
