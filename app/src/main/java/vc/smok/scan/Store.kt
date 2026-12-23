package vc.smok.scan

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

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

/** Each document is a folder under [root] holding doc.json and its page JPEGs. */
class Store(private val root: File) {
    private val json = Json { ignoreUnknownKeys = true }

    init {
        root.mkdirs()
    }

    fun file(doc: Doc, name: String) = File(File(root, doc.id), name)

    fun list(): List<Doc> = root.listFiles().orEmpty()
        .mapNotNull { dir -> runCatching { json.decodeFromString<Doc>(File(dir, "doc.json").readText()) }.getOrNull() }
        .sortedByDescending { it.created }

    fun save(doc: Doc) {
        val dir = File(root, doc.id).apply { mkdirs() }
        val tmp = File(dir, "doc.json.tmp")
        tmp.writeText(json.encodeToString(doc))
        tmp.renameTo(File(dir, "doc.json"))
        prune(doc)
    }

    fun delete(doc: Doc) = File(root, doc.id).deleteRecursively()

    /** Removes images no page refers to any more (after edits or page deletes). */
    private fun prune(doc: Doc) {
        val keep = doc.pages.flatMap { listOf(it.original, it.file) }.toSet() + "doc.json"
        File(root, doc.id).listFiles().orEmpty().filter { it.name !in keep }.forEach { it.delete() }
    }
}
