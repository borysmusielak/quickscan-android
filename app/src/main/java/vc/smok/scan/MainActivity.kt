package vc.smok.scan

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.os.Build
import android.os.Bundle
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.calculateEndPadding
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.displayCutoutPadding
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.RotateLeft
import androidx.compose.material.icons.automirrored.filled.RotateRight
import androidx.compose.material.icons.filled.AddAPhoto
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DocumentScanner
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import coil3.compose.AsyncImage
import com.google.mlkit.vision.documentscanner.GmsDocumentScannerOptions
import com.google.mlkit.vision.documentscanner.GmsDocumentScanning
import com.google.mlkit.vision.documentscanner.GmsDocumentScanningResult
import java.io.File
import kotlin.math.min

class MainActivity : ComponentActivity() {
    private val model: AppModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent { ScanTheme { App(model) } }
    }
}

@Composable
fun ScanTheme(content: @Composable () -> Unit) {
    val dark = isSystemInDarkTheme()
    val ctx = LocalContext.current
    val colors = when {
        Build.VERSION.SDK_INT >= 31 -> if (dark) dynamicDarkColorScheme(ctx) else dynamicLightColorScheme(ctx)
        dark -> darkColorScheme()
        else -> lightColorScheme()
    }
    MaterialTheme(colorScheme = colors, content = content)
}

@Composable
fun App(model: AppModel) {
    val ctx = LocalContext.current
    val activity = ctx as Activity

    val scanLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val pages = GmsDocumentScanningResult.fromActivityResultIntent(result.data)?.pages.orEmpty()
            model.onScanned(pages.map { it.imageUri })
        }
    }
    val scan = { target: String? ->
        model.scanTarget = target
        // Google's on-device scanner: edge detection, auto-crop, perspective fix, filters, multi-page.
        val options = GmsDocumentScannerOptions.Builder()
            .setScannerMode(GmsDocumentScannerOptions.SCANNER_MODE_FULL)
            .setGalleryImportAllowed(true)
            .setResultFormats(GmsDocumentScannerOptions.RESULT_FORMAT_JPEG)
            .build()
        GmsDocumentScanning.getClient(options).getStartScanIntent(activity)
            .addOnSuccessListener { scanLauncher.launch(IntentSenderRequest.Builder(it).build()) }
            .addOnFailureListener { model.message = "Scanner unavailable: ${it.message}" }
        Unit
    }

    val saveLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/pdf")) { uri ->
        val id = model.saveTarget
        if (uri != null && id != null) model.saveTo(id, uri)
        model.saveTarget = null
    }

    val share = { doc: Doc -> model.share(doc.id) }
    val save = { doc: Doc ->
        model.saveTarget = doc.id
        saveLauncher.launch(AppModel.fileName(doc))
    }

    BackHandler(enabled = model.screen != Screen.Home) { model.back() }

    when (val s = model.screen) {
        Screen.Home -> HomeScreen(model, onScan = { scan(null) }, onShare = share)
        is Screen.DocView -> model.doc(s.id)?.let { doc ->
            DocScreen(model, doc, onAddPages = { scan(doc.id) }, onShare = { share(doc) }, onSave = { save(doc) })
        } ?: LaunchedEffect(Unit) { model.screen = Screen.Home }
        is Screen.PageView -> model.doc(s.id)?.takeIf { s.index in it.pages.indices }?.let { doc ->
            PageScreen(model, doc, s.index)
        } ?: LaunchedEffect(Unit) { model.screen = Screen.Home }
    }

    model.busy?.let { label ->
        Dialog(onDismissRequest = {}, properties = DialogProperties(dismissOnBackPress = false, dismissOnClickOutside = false)) {
            Surface(shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.padding(24.dp), verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(28.dp))
                    Spacer(Modifier.width(20.dp))
                    Text(label)
                }
            }
        }
    }

    // Opened from whichever activity is current when the PDF is ready, not the one that asked for it.
    LaunchedEffect(model.shareReady) {
        model.shareReady?.let { (doc, file) ->
            model.shareReady = null
            sharePdf(ctx, doc, file)
        }
    }

    LaunchedEffect(model.message) {
        model.message?.let {
            Toast.makeText(ctx, it, Toast.LENGTH_LONG).show()
            model.message = null
        }
    }
}

private fun sharePdf(ctx: Context, doc: Doc, file: File) {
    val uri = FileProvider.getUriForFile(ctx, "${ctx.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND)
        .setType("application/pdf")
        .putExtra(Intent.EXTRA_STREAM, uri)
        .putExtra(Intent.EXTRA_SUBJECT, doc.name)
        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    ctx.startActivity(Intent.createChooser(send, doc.name))
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(model: AppModel, onScan: () -> Unit, onShare: (Doc) -> Unit) {
    Scaffold(
        topBar = { TopAppBar(title = { Text("QuickScan") }) },
        floatingActionButton = {
            ExtendedFloatingActionButton(
                onClick = onScan,
                icon = { Icon(Icons.Default.DocumentScanner, null) },
                text = { Text("Scan") },
            )
        },
    ) { padding ->
        if (!model.loaded) return@Scaffold
        if (model.docs.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding), contentAlignment = Alignment.Center) {
                Text("Tap Scan to scan your first document", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            return@Scaffold
        }
        val dir = LocalLayoutDirection.current
        LazyColumn(
            contentPadding = PaddingValues(
                start = padding.calculateStartPadding(dir),
                top = padding.calculateTopPadding(),
                end = padding.calculateEndPadding(dir),
                bottom = padding.calculateBottomPadding() + 88.dp, // clear of the Scan button
            ),
        ) {
            items(model.docs, key = { it.id }) { doc ->
                ListItem(
                    modifier = Modifier.clickable { model.screen = Screen.DocView(doc.id) },
                    leadingContent = { Thumb(model.file(doc, doc.pages.first()), Modifier.width(48.dp).height(64.dp)) },
                    headlineContent = { Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    supportingContent = {
                        val pages = if (doc.pages.size == 1) "1 page" else "${doc.pages.size} pages"
                        val date = DateUtils.formatDateTime(
                            LocalContext.current, doc.created,
                            DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH,
                        )
                        Text("$pages · $date")
                    },
                    trailingContent = {
                        IconButton(onClick = { onShare(doc) }) { Icon(Icons.Default.Share, "Share") }
                    },
                )
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DocScreen(model: AppModel, doc: Doc, onAddPages: () -> Unit, onShare: () -> Unit, onSave: () -> Unit) {
    var renaming by rememberSaveable { mutableStateOf(false) }
    var deleting by rememberSaveable { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text(doc.name, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.clickable { renaming = true }) },
                actions = {
                    IconButton(onClick = { renaming = true }) { Icon(Icons.Default.Edit, "Rename") }
                    IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, "Delete") }
                },
            )
        },
        bottomBar = {
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().displayCutoutPadding().padding(horizontal = 16.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilledTonalButton(onClick = onAddPages) { Icon(Icons.Default.AddAPhoto, null); Spacer(Modifier.width(6.dp)); Text("Add") }
                FilledTonalButton(onClick = onSave) { Icon(Icons.Default.Download, null); Spacer(Modifier.width(6.dp)); Text("Save") }
                Button(onClick = onShare, modifier = Modifier.weight(1f)) { Icon(Icons.Default.Share, null); Spacer(Modifier.width(6.dp)); Text("Share PDF") }
            }
        },
    ) { padding ->
        val dir = LocalLayoutDirection.current
        LazyVerticalGrid(
            columns = GridCells.Adaptive(150.dp),
            contentPadding = PaddingValues(
                padding.calculateStartPadding(dir) + 16.dp,
                padding.calculateTopPadding() + 8.dp,
                padding.calculateEndPadding(dir) + 16.dp,
                padding.calculateBottomPadding() + 16.dp,
            ),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            itemsIndexed(doc.pages, key = { _, p -> p.file }) { i, page ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Thumb(model.file(doc, page), Modifier.fillMaxWidth().aspectRatio(0.72f).clickable { model.screen = Screen.PageView(doc.id, i) })
                    Text("${i + 1}", style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(top = 4.dp))
                }
            }
        }
    }

    if (renaming) {
        var name by rememberSaveable { mutableStateOf(doc.name) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("Rename") },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton(onClick = { model.rename(doc.id, name); renaming = false }) { Text("Save") } },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("Cancel") } },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this document?") },
            text = { Text(if (doc.pages.size == 1) "Its page will be removed from the app." else "All ${doc.pages.size} pages will be removed from the app.") },
            confirmButton = { TextButton(onClick = { model.delete(doc.id); deleting = false }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PageScreen(model: AppModel, doc: Doc, index: Int) {
    val page = doc.pages[index]
    // Edits preview live on the original; "Apply" bakes them into a new page image.
    var rotation by rememberSaveable(page.file) { mutableIntStateOf(page.rotation) }
    var brightness by rememberSaveable(page.file) { mutableFloatStateOf(page.brightness) }
    var contrast by rememberSaveable(page.file) { mutableFloatStateOf(page.contrast) }
    val changed = rotation != page.rotation || brightness != page.brightness || contrast != page.contrast
    val original = model.original(doc, page)
    val aspect = remember(page.original) {
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(original.path, o)
        if (o.outWidth > 0 && o.outHeight > 0) o.outWidth.toFloat() / o.outHeight else 0.72f
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { IconButton(onClick = { model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                title = { Text("Page ${index + 1} of ${doc.pages.size}") },
                actions = {
                    IconButton(onClick = { model.movePage(doc.id, page.file, -1) }, enabled = index > 0) { Icon(Icons.Default.ChevronLeft, "Move earlier") }
                    IconButton(onClick = { model.movePage(doc.id, page.file, 1) }, enabled = index < doc.pages.lastIndex) { Icon(Icons.Default.ChevronRight, "Move later") }
                    IconButton(onClick = { model.deletePage(doc.id, page.file) }) { Icon(Icons.Default.Delete, "Delete page") }
                },
            )
        },
    ) { padding ->
        // Scaffold's padding already includes the system bars; don't add them again.
        BoxWithConstraints(Modifier.fillMaxSize().padding(padding)) {
            val preview = @Composable { modifier: Modifier ->
                PagePreview(original, aspect, rotation, brightness, contrast, modifier)
            }
            val controls = @Composable { modifier: Modifier ->
                Column(modifier.verticalScroll(rememberScrollState())) {
                    Column(Modifier.padding(horizontal = 20.dp)) {
                        Text("Brightness", style = MaterialTheme.typography.labelLarge)
                        Slider(brightness, { brightness = it }, valueRange = -100f..100f)
                        Text("Contrast", style = MaterialTheme.typography.labelLarge)
                        Slider(contrast, { contrast = it }, valueRange = 0.5f..2.5f)
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = { rotation = (rotation + 270) % 360 }) { Icon(Icons.AutoMirrored.Filled.RotateLeft, "Rotate left") }
                        IconButton(onClick = { rotation = (rotation + 90) % 360 }) { Icon(Icons.AutoMirrored.Filled.RotateRight, "Rotate right") }
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = { rotation = 0; brightness = 0f; contrast = 1f }) { Text("Reset") }
                        Button(onClick = { model.editPage(doc.id, page.file, rotation, brightness, contrast) }, enabled = changed) { Text("Apply") }
                    }
                }
            }
            if (maxWidth > maxHeight) {
                val controlsWidth = minOf(360.dp, maxWidth / 2)
                Row(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxHeight())
                    controls(Modifier.width(controlsWidth).fillMaxHeight())
                }
            } else {
                Column(Modifier.fillMaxSize()) {
                    preview(Modifier.weight(1f).fillMaxWidth())
                    controls(Modifier.fillMaxWidth())
                }
            }
        }
    }
}

/** The original page with unapplied edits previewed live (color matrix plus rotation, kept fitted in the box). */
@Composable
private fun PagePreview(original: File, aspect: Float, rotation: Int, brightness: Float, contrast: Float, modifier: Modifier) {
    BoxWithConstraints(modifier.padding(16.dp), contentAlignment = Alignment.Center) {
        if (maxWidth <= 0.dp || maxHeight <= 0.dp) return@BoxWithConstraints
        // Size of the image fitted unrotated, then shrunk so it still fits when turned sideways.
        val boxAspect = maxWidth / maxHeight
        val (w, h) = if (aspect > boxAspect) maxWidth to maxWidth / aspect else maxHeight * aspect to maxHeight
        val fit = if (rotation % 180 != 0) min(maxWidth / h, maxHeight / w) else 1f
        AsyncImage(
            model = original,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            colorFilter = ColorFilter.colorMatrix(ColorMatrix(Images.colorMatrix(brightness, contrast))),
            modifier = Modifier.width(w).height(h).graphicsLayer {
                rotationZ = rotation.toFloat()
                scaleX = fit
                scaleY = fit
            },
        )
    }
}

@Composable
private fun Thumb(file: File, modifier: Modifier) {
    Card(modifier, shape = RoundedCornerShape(6.dp), border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)) {
        AsyncImage(
            model = file,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize().clip(RoundedCornerShape(6.dp)).background(Color.White),
        )
    }
}
