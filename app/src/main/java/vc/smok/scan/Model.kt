package vc.smok.scan

import android.app.Application
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

sealed interface Screen {
    data object Home : Screen
    data class DocView(val id: String) : Screen
    data class PageView(val id: String, val index: Int) : Screen
}

class AppModel(private val app: Application) : AndroidViewModel(app) {
    private val store = Store(File(app.filesDir, "docs"))

    var docs by mutableStateOf(store.list())
        private set
    var screen by mutableStateOf<Screen>(Screen.Home)
    /** Non-null while a blocking job runs; shown in a progress dialog. */
    var busy by mutableStateOf<String?>(null)
        private set
    var message by mutableStateOf<String?>(null)

    /** Document the next scanner result is appended to; null starts a new one. */
    var scanTarget: String? = null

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
        val target = scanTarget?.let(::doc)
        job("Saving pages…") {
            val doc = target ?: Doc(UUID.randomUUID().toString(), defaultName(), System.currentTimeMillis(), emptyList())
            val pages = withContext(Dispatchers.IO) {
                uris.map { uri -> newImage().also { Images.import(app, uri, store.file(doc, it)) }.let { Page(it, it) } }
            }
            save(doc.copy(pages = doc.pages + pages))
            screen = Screen.DocView(doc.id)
        }
    }

    fun rename(doc: Doc, name: String) {
        if (name.isNotBlank()) job(null) { save(doc.copy(name = name.trim())) }
    }

    fun delete(doc: Doc) = job(null) {
        withContext(Dispatchers.IO) { store.delete(doc) }
        docs = docs - doc
        screen = Screen.Home
    }

    fun editPage(doc: Doc, index: Int, rotation: Int, brightness: Float, contrast: Float) = job("Applying…") {
        val page = doc.pages[index]
        val name = newImage()
        withContext(Dispatchers.IO) { Images.render(store.file(doc, page.original), rotation, brightness, contrast, store.file(doc, name)) }
        val edited = page.copy(file = name, rotation = rotation, brightness = brightness, contrast = contrast)
        save(doc.copy(pages = doc.pages.toMutableList().apply { set(index, edited) }))
    }

    fun movePage(doc: Doc, index: Int, to: Int) {
        if (to !in doc.pages.indices) return
        job(null) {
            save(doc.copy(pages = doc.pages.toMutableList().apply { add(to, removeAt(index)) }))
            screen = Screen.PageView(doc.id, to)
        }
    }

    fun deletePage(doc: Doc, index: Int) = job(null) {
        val pages = doc.pages.toMutableList().apply { removeAt(index) }
        if (pages.isEmpty()) {
            withContext(Dispatchers.IO) { store.delete(doc) }
            docs = docs - doc
            screen = Screen.Home
        } else {
            save(doc.copy(pages = pages))
            screen = Screen.DocView(doc.id)
        }
    }

    /** Builds (or reuses, if the document hasn't changed since) the PDF, then hands it to [then]. */
    fun pdf(doc: Doc, then: suspend (File) -> Unit) = job("Preparing PDF…") {
        val dir = File(app.cacheDir, "pdf/${doc.id}")
        val out = File(dir, "${doc.hashCode().toUInt()}/${fileName(doc)}")
        if (!out.exists()) {
            withContext(Dispatchers.IO) {
                dir.deleteRecursively()
                out.parentFile!!.mkdirs()
            }
            val tmp = File(out.parentFile, "building.tmp")
            Pdf.build(app, store, doc, tmp) { busy = "Reading text · page ${it + 1} of ${doc.pages.size}" }
            tmp.renameTo(out)
        }
        then(out)
    }

    fun saveTo(doc: Doc, uri: Uri) = pdf(doc) { file ->
        withContext(Dispatchers.IO) {
            app.contentResolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
        }
        message = "Saved"
    }

    private suspend fun save(doc: Doc) {
        withContext(Dispatchers.IO) { store.save(doc) }
        docs = if (docs.any { it.id == doc.id }) docs.map { if (it.id == doc.id) doc else it } else listOf(doc) + docs
    }

    private fun job(label: String?, block: suspend () -> Unit) {
        viewModelScope.launch {
            busy = label
            try {
                block()
            } catch (e: Exception) {
                message = "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                busy = null
            }
        }
    }

    private fun newImage() = "${UUID.randomUUID()}.jpg"

    private fun defaultName() = "Scan " + SimpleDateFormat("yyyy-MM-dd HH.mm", Locale.getDefault()).format(Date())

    companion object {
        fun fileName(doc: Doc) = doc.name.replace(Regex("[\\\\/:*?\"<>|]"), "_") + ".pdf"
    }
}
