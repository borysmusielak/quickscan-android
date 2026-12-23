package vc.smok.scan

import android.app.Application
import android.net.Uri
import android.provider.DocumentsContract
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface Screen {
    data object Home : Screen
    data class DocView(val id: String) : Screen
    data class PageView(val id: String, val index: Int) : Screen
}

class AppModel(private val app: Application, private val state: SavedStateHandle) : AndroidViewModel(app) {
    private val store = Store(File(app.filesDir, "docs"))
    private val jobs = Mutex()

    var docs by mutableStateOf(emptyList<Doc>())
        private set
    /** False until the library has been read from disk, so Home doesn't flash its empty state. */
    var loaded by mutableStateOf(false)
        private set
    var screen by mutableStateOf<Screen>(Screen.Home)
    /** Non-null while a blocking job runs; shown in a progress dialog. */
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)
    /** A finished PDF waiting for the UI to open the share sheet (the job may outlive the activity that asked). */
    var shareReady by mutableStateOf<Pair<Doc, File>?>(null)

    // Targets of pending scanner / Save-picker results. Kept in SavedStateHandle so they survive the
    // activity (or the whole process) being recreated while the other app is in front.
    /** Document the next scanner result is appended to; null starts a new one. */
    var scanTarget: String?
        get() = state["scanTarget"]
        set(value) = state.set("scanTarget", value)
    /** Document the next Save-picker result is written from. */
    var saveTarget: String?
        get() = state["saveTarget"]
        set(value) = state.set("saveTarget", value)

    init {
        job(null) {
            docs = withContext(Dispatchers.IO) {
                store.repair()
                store.list()
            }
            loaded = true
        }
    }

    fun doc(id: String) = docs.find { it.id == id }
    fun file(doc: Doc, page: Page) = store.file(doc, page.file)
    fun original(doc: Doc, page: Page) = store.file(doc, page.original)

    fun back() {
        screen = when (val s = screen) {
            is Screen.PageView -> Screen.DocView(s.id)
            else -> Screen.Home
        }
    }

    fun onScanned(uris: List<Uri>) {
        if (uris.isEmpty()) return
        val targetId = scanTarget
        job("Saving pages…") {
            val doc = targetId?.let(::doc) ?: Doc(UUID.randomUUID().toString(), defaultName(), System.currentTimeMillis(), emptyList())
            val pages = withContext(Dispatchers.IO) {
                // Two at a time: faster than one, without holding many full-size bitmaps in memory.
                val gate = Semaphore(2)
                uris.map { uri ->
                    async { gate.withPermit { newImage().also { Images.import(app, uri, store.file(doc, it)) }.let { Page(it, it) } } }
                }.awaitAll()
            }
            save(doc.copy(pages = doc.pages + pages))
            withContext(Dispatchers.IO) { uris.forEach(::deleteScannerCopy) }
            screen = Screen.DocView(doc.id)
        }
    }

    fun rename(id: String, name: String) {
        val clean = name.trim().take(MAX_NAME)
        if (clean.isNotEmpty()) job(null) { doc(id)?.let { save(it.copy(name = clean)) } }
    }

    fun delete(id: String) = job(null) {
        doc(id)?.let { forget(it) }
        screen = Screen.Home
    }

    // Page actions identify the page by its file name rather than its index, and re-read the document
    // inside the job, so a queued second tap acts on the current state instead of a stale snapshot.

    fun editPage(id: String, pageFile: String, rotation: Int, brightness: Float, contrast: Float) = job("Applying…") {
        val doc = doc(id) ?: return@job
        val index = doc.pages.indexOfFirst { it.file == pageFile }.takeIf { it >= 0 } ?: return@job
        val page = doc.pages[index]
        // Edits reset to none: point back at the original instead of re-encoding it.
        val name = if (rotation % 360 == 0 && brightness == 0f && contrast == 1f) page.original else newImage()
        if (name != page.original) {
            withContext(Dispatchers.IO) { Images.render(store.file(doc, page.original), rotation, brightness, contrast, store.file(doc, name)) }
        }
        val edited = page.copy(file = name, rotation = rotation, brightness = brightness, contrast = contrast)
        save(doc.copy(pages = doc.pages.toMutableList().apply { set(index, edited) }))
    }

    fun movePage(id: String, pageFile: String, by: Int) = job(null) {
        val doc = doc(id) ?: return@job
        val index = doc.pages.indexOfFirst { it.file == pageFile }.takeIf { it >= 0 } ?: return@job
        val to = index + by
        if (to !in doc.pages.indices) return@job
        save(doc.copy(pages = doc.pages.toMutableList().apply { add(to, removeAt(index)) }))
        screen = Screen.PageView(doc.id, to)
    }

    fun deletePage(id: String, pageFile: String) = job(null) {
        val doc = doc(id) ?: return@job
        val pages = doc.pages.filter { it.file != pageFile }
        if (pages.size == doc.pages.size) return@job
        if (pages.isEmpty()) {
            forget(doc)
            screen = Screen.Home
        } else {
            save(doc.copy(pages = pages))
            screen = Screen.DocView(doc.id)
        }
    }

    fun share(id: String) = job("Preparing PDF…") {
        val doc = doc(id) ?: return@job
        shareReady = doc to buildPdf(doc)
    }

    fun saveTo(id: String, uri: Uri) = job("Preparing PDF…") {
        try {
            val file = buildPdf(doc(id) ?: error("document no longer exists"))
            withContext(Dispatchers.IO) {
                // "wt" truncates: plain "w" leaves the old tail behind when overwriting a larger file.
                app.contentResolver.openOutputStream(uri, "wt")!!.use { out -> file.inputStream().use { it.copyTo(out) } }
            }
            message = "Saved"
        } catch (e: Exception) {
            // The picker already created the target; don't leave an empty or partial PDF behind.
            withContext(Dispatchers.IO) { runCatching { DocumentsContract.deleteDocument(app.contentResolver, uri) } }
            throw e
        }
    }

    /** Builds (or reuses, if the document hasn't changed since) the PDF. */
    private suspend fun buildPdf(doc: Doc): File {
        val out = File(pdfDir(doc), "v${Pdf.VERSION}-${doc.hashCode().toUInt()}/${fileName(doc)}")
        if (!out.exists()) {
            withContext(Dispatchers.IO) {
                pdfDir(doc).deleteRecursively()
                out.parentFile!!.mkdirs()
            }
            val tmp = File(out.parentFile, "building.tmp")
            Pdf.build(app, store, doc, tmp) { busy = "Reading text · page ${it + 1} of ${doc.pages.size}" }
            if (!tmp.renameTo(out)) throw IOException("Couldn't write the PDF")
        }
        return out
    }

    private fun pdfDir(doc: Doc) = File(app.cacheDir, "pdf/${doc.id}")

    /** Removes a document along with its exported PDF, which holds a full copy of the pages and text. */
    private suspend fun forget(doc: Doc) {
        withContext(Dispatchers.IO) {
            store.delete(doc)
            pdfDir(doc).deleteRecursively()
        }
        docs = docs.filter { it.id != doc.id }
    }

    /** The ML Kit scanner leaves full-size copies of every page in our cache dir; drop them once imported. */
    private fun deleteScannerCopy(uri: Uri) {
        val path = uri.path ?: return
        if (uri.scheme != "file") return
        val file = File(path).canonicalFile
        if (file.path.startsWith(app.cacheDir.canonicalPath + File.separator)) file.delete()
    }

    private suspend fun save(doc: Doc) {
        withContext(Dispatchers.IO) { store.save(doc) }
        docs = if (docs.any { it.id == doc.id }) docs.map { if (it.id == doc.id) doc else it } else listOf(doc) + docs
    }

    /** Runs jobs one at a time, so overlapping taps can't prune each other's freshly written images. */
    private fun job(label: String?, block: suspend () -> Unit) {
        viewModelScope.launch {
            jobs.withLock {
                busy = label
                try {
                    block()
                } catch (e: Exception) {
                    message = "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
                } catch (e: OutOfMemoryError) {
                    message = "Not enough memory. Try splitting the document into smaller ones."
                } finally {
                    busy = null
                }
            }
        }
    }

    private fun newImage() = "${UUID.randomUUID()}.jpg"

    private fun defaultName() = "Scan " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date())

    companion object {
        private const val MAX_NAME = 120

        /** Safe file name, kept well under the 255-byte limit even for multi-byte (e.g. CJK, emoji) names. */
        fun fileName(doc: Doc): String {
            var base = doc.name.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            while (base.toByteArray().size > 200) base = base.dropLast(1)
            return "$base.pdf"
        }
    }
}
