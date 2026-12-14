package app.penaringan

import android.app.Activity
import android.app.AlertDialog
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.net.Uri
import android.view.Gravity
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.view.inputmethod.InputMethodManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.LinearLayout
import android.widget.TextView
import android.text.InputFilter
import java.util.concurrent.CancellationException
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.roundToInt

class MainActivity : Activity() {
    private lateinit var pad: WritingPad
    private lateinit var store: ScratchStore
    private lateinit var documents: DocumentFiles
    private lateinit var status: TextView
    private lateinit var compactStatus: TextView
    private lateinit var rootView: View
    private lateinit var appHeader: View
    private lateinit var editorHeader: View
    private lateinit var zoomControls: View
    private lateinit var fullScreenToggle: TextView
    private lateinit var pageActions: TextView
    private val secondaryTools = ArrayList<View>()
    private lateinit var undo: TextView
    private lateinit var clear: TextView
    private lateinit var lasso: TextView
    private lateinit var imports: TextView
    private lateinit var shelf: TextView
    private lateinit var export: TextView
    private lateinit var previous: TextView
    private lateinit var next: TextView
    private lateinit var pageNumber: TextView
    private lateinit var documentTitle: TextView
    private lateinit var editorPane: LinearLayout
    private lateinit var libraryPane: LinearLayout
    private lateinit var libraryPanel: LibraryPanel
    private lateinit var libraryHeading: TextView
    private lateinit var closeFolder: TextView
    private lateinit var newBook: TextView
    private lateinit var newFolder: TextView
    private lateinit var addPage: TextView
    private lateinit var zoomOut: TextView
    private lateinit var zoomIn: TextView
    private lateinit var fit: TextView
    private lateinit var zoomLevel: TextView
    private var pendingSaves = 0
    private val failedSaves = LinkedHashSet<PageKey>()
    private val saveFailed get() = failedSaves.isNotEmpty()
    private var loadFailed = false
    private var colorIndex = 0
    private var widthIndex = 1
    private var document = DocumentRef.scratch
    private var pageIndex = 0
    private var pageLoaded = false
    private var loadingPage = false
    private var editorVisible = false
    private var fullScreen = false
    private var library = NotebookLibrary(emptyList(), emptyList())
    private var folderId: Long? = null
    private var busy: String? = null
    private var awaitingPicker = false
    private var exportKey: PageKey? = null
    private var cancelTransfer: AtomicBoolean? = null
    private var deferredResult: (() -> Unit)? = null
    private val pageKey get() = PageKey(document.id, pageIndex)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS)
        store = ScratchStore(this)
        documents = DocumentFiles(this, store)
        pad = WritingPad(this)
        pad.onEdit = { page, edit ->
            val key = PageKey(document.id, page)
            save(key) { store.apply(key, edit) }
        }
        pad.onLasso = { page, selection ->
            val current = pad.snapshot(page)
            work("Memilih coretan…", { selection.hitMarks(current) }) { removed ->
                if (removed.isEmpty()) message("Tidak ada coretan di dalam lasso.")
                else if (pad.tool == InkTool.MOVE) pad.select(page, removed)
                else pad.delete(page, removed)
            }
        }
        pad.onViewportChanged = ::viewportChanged
        awaitingPicker = savedInstanceState?.getBoolean("picker") ?: false
        fullScreen = savedInstanceState?.getBoolean("fullScreen") ?: false
        folderId = savedInstanceState?.takeIf { it.containsKey("folder") }?.getLong("folder")
        savedInstanceState?.takeIf { it.containsKey("exportDocument") }?.let {
            exportKey = PageKey(it.getLong("exportDocument"), it.getInt("exportPage"))
        }
        val prefs = getSharedPreferences("pen", MODE_PRIVATE)
        colorIndex = prefs.getInt("color", 0).coerceIn(COLORS.indices)
        widthIndex = prefs.getInt("width", 1).coerceIn(WIDTHS.indices)
        updatePen()

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(SHELL)
            setOnApplyWindowInsetsListener { view, insets ->
                if (Build.VERSION.SDK_INT >= 30) {
                    val bars = insets.getInsets(
                        WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout(),
                    )
                    view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    val cutout = insets.displayCutout
                    @Suppress("DEPRECATION")
                    view.setPadding(
                        if (fullScreenVisible) cutout?.safeInsetLeft ?: 0 else insets.systemWindowInsetLeft,
                        if (fullScreenVisible) cutout?.safeInsetTop ?: 0 else insets.systemWindowInsetTop,
                        if (fullScreenVisible) cutout?.safeInsetRight ?: 0 else insets.systemWindowInsetRight,
                        if (fullScreenVisible) cutout?.safeInsetBottom ?: 0 else insets.systemWindowInsetBottom,
                    )
                }
                insets
            }
        }
        rootView = root
        appHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), 0, dp(12), 0)
            minimumHeight = dp(56)
            addView(label("PenaRingan", 23).apply {
                typeface = Typeface.create("sans-serif", Typeface.BOLD)
                isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
            status = control("Memuat…") {
                when {
                    cancelTransfer != null -> {
                        cancelTransfer?.set(true)
                        updateStatus()
                    }
                    loadFailed && editorVisible -> {
                        loadFailed = false
                        updateStatus()
                        loadPages()
                    }
                    loadFailed -> load()
                    saveFailed && pendingSaves == 0 -> failedSaves.toList().forEach { key ->
                        val snapshot = pad.snapshot(key.index)
                        save(key, retry = true) { store.replace(key, snapshot) }
                    }
                }
            }
            status.textSize = 12f
            addView(status)
        }
        root.addView(appHeader)
        libraryPanel = LibraryPanel(this).apply {
            openFolder = { folder ->
                if (canNavigate()) setFolder(folder.id)
            }
            openDocument = { document ->
                if (canNavigate()) {
                    hideKeyboard()
                    showDocument(document, document.lastPage)
                }
            }
            manageFolder = ::showFolderActions
            manageDocument = ::showDocumentActions
        }
        libraryPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isFocusableInTouchMode = true
            addView(LinearLayout(this@MainActivity).apply {
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(12), 0, dp(12), 0)
                libraryHeading = label("", 19).apply { isAccessibilityHeading = true }
                addView(libraryHeading, LinearLayout.LayoutParams(0, -2, 1f))
            })
            addView(LinearLayout(this@MainActivity).apply {
                closeFolder = control("‹ Perpustakaan") { if (canNavigate()) setFolder(null) }
                addView(closeFolder)
                newBook = control("+ Buku") { createBook() }
                newFolder = control("+ Folder") { createFolder() }
                imports = control("Impor") { showImportChoices() }
                addView(newBook)
                addView(newFolder)
                addView(imports)
            })
            addView(libraryPanel, LinearLayout.LayoutParams(-1, 0, 1f))
        }
        editorPane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        root.addView(libraryPane, LinearLayout.LayoutParams(-1, 0, 1f))
        root.addView(editorPane, LinearLayout.LayoutParams(-1, 0, 1f))

        val toolbar = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            lasso = control("Pena") {
                if (!idle() || pad.hasPendingInk) return@control
                choose("Alat tulis", InkTool.entries.map { it.label }.toTypedArray(), pad.tool.ordinal) { index ->
                    pad.tool = InkTool.entries[index]
                    updateStatus()
                }
            }
            lasso.contentDescription = "Pilih alat tulis"
            addView(lasso)
            val tint = control("Warna") {}
            tint.setTextColor(COLORS[colorIndex])
            tint.setOnClickListener {
                choose("Warna pena", COLOR_NAMES, colorIndex) {
                    colorIndex = it
                    tint.setTextColor(COLORS[it])
                    updatePen()
                }
            }
            addView(tint)
            secondaryTools.add(tint)
            val size = control(WIDTH_NAMES[widthIndex]) {}
            size.setOnClickListener {
                choose("Ukuran pena", WIDTH_NAMES, widthIndex) {
                    widthIndex = it
                    size.text = WIDTH_NAMES[it]
                    updatePen()
                }
            }
            addView(size)
            secondaryTools.add(size)
            undo = control("Urungkan") { if (idle()) pad.undo() }
            addView(undo)
            clear = control("Kosongkan") { confirmClear() }
            addView(clear)
            secondaryTools.add(clear)
        }
        editorPane.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(HorizontalScrollView(this@MainActivity).apply {
                isHorizontalScrollBarEnabled = false
                addView(toolbar)
            }, LinearLayout.LayoutParams(0, -2, 1f))
            pageActions = control("⋮") { showPageActions() }.apply {
                contentDescription = "Menu halaman"
            }
            fullScreenToggle = control("Layar penuh") { toggleFullScreen() }
            addView(pageActions)
            addView(fullScreenToggle)
        })
        compactStatus = control("") { if (status.isEnabled) status.performClick() }.apply { textSize = 12f }
        editorHeader = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(10), 0, dp(10), 0)
            shelf = control("Perpustakaan") { leaveEditor() }
            export = control("Ekspor") { showExportChoices() }
            addView(shelf)
            addView(export)
            documentTitle = label("", 13).apply {
                gravity = Gravity.END or Gravity.CENTER_VERTICAL
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
                setTextColor(MUTED)
            }
            addView(documentTitle, LinearLayout.LayoutParams(0, -1, 1f))
        }
        editorPane.addView(editorHeader)
        editorPane.addView(FrameLayout(this).apply {
            addView(pad, FrameLayout.LayoutParams(-1, -1))
            addView(compactStatus, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.END))
            setBackgroundColor(DESK)
        }, LinearLayout.LayoutParams(-1, 0, 1f))
        editorPane.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER
            previous = control("‹") { if (pad.ready && pageIndex > 0) pad.goTo(pageIndex - 1) }.apply {
                contentDescription = "Halaman sebelumnya"
            }
            next = control("›") {
                if (pad.ready && pageIndex + 1 < document.pageCount) pad.goTo(pageIndex + 1)
            }.apply {
                contentDescription = "Halaman berikutnya"
            }
            pageNumber = label("", 12).apply {
                setTextColor(MUTED)
                gravity = Gravity.CENTER
            }
            addView(previous)
            addView(pageNumber, LinearLayout.LayoutParams(0, -2, 1f))
            addView(next)
            addPage = control("+ Halaman") { appendPage() }
            addView(addPage)
        })
        zoomControls = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            zoomOut = control("−") { pad.changeZoom(0.8f) }.apply { contentDescription = "Perkecil halaman" }
            zoomIn = control("+") { pad.changeZoom(1.25f) }.apply { contentDescription = "Perbesar halaman" }
            fit = control("Pas Halaman") { pad.fitPage() }
            zoomLevel = label("", 12).apply {
                gravity = Gravity.CENTER
                setTextColor(MUTED)
                minWidth = dp(48)
            }
            addView(zoomOut)
            addView(zoomLevel)
            addView(zoomIn)
            addView(fit)
        }
        editorPane.addView(zoomControls)
        setContentView(root)
        if (Build.VERSION.SDK_INT < 35) {
            @Suppress("DEPRECATION")
            window.decorView.systemUiVisibility = window.decorView.systemUiVisibility or
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE or View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or
                View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
        }
        root.requestApplyInsets()
        applyFullScreen()
        libraryPane.requestFocus()
        if (Build.VERSION.SDK_INT >= 33) {
            onBackInvokedDispatcher.registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT,
            ) { navigateBack() }
        }
        val editorRestore = savedInstanceState?.takeIf { it.containsKey("openDocument") }
            ?.let { PageKey(it.getLong("openDocument"), it.getInt("openPage")) }
        load(editorRestore)
    }

    override fun onPause() {
        pad.cancelPen()
        if (editorVisible && pageLoaded) storeLastPage()
        super.onPause()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus && fullScreenVisible && ::rootView.isInitialized) updateSystemBars()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("picker", awaitingPicker)
        outState.putBoolean("fullScreen", fullScreen)
        folderId?.let { outState.putLong("folder", it) }
        if (editorVisible && pageLoaded) {
            outState.putLong("openDocument", document.id)
            outState.putInt("openPage", pageIndex)
        }
        exportKey?.let {
            outState.putLong("exportDocument", it.documentId)
            outState.putInt("exportPage", it.index)
        }
    }

    override fun onDestroy() {
        ScratchStore.worker.execute { store.close() }
        super.onDestroy()
    }

    @Deprecated("Legacy back for Android 10–12.")
    @SuppressLint("GestureBackNavigation") // API 33+ uses the registered OnBackInvokedCallback.
    override fun onBackPressed() = navigateBack()

    private fun navigateBack() {
        if (fullScreenVisible) {
            toggleFullScreen()
            return
        }
        if (!canNavigate()) {
            if (saveFailed || pendingSaves > 0) message("Tunggu sampai tulisan tersimpan.")
            return
        }
        when {
            editorVisible -> leaveEditor()
            folderId != null -> setFolder(null)
            else -> finish()
        }
    }

    private fun load(restore: PageKey? = null) {
        loadFailed = false
        val prefs = getSharedPreferences("pen", MODE_PRIVATE)
        work("Memuat…", {
            if (!prefs.getBoolean("libraryMigrated", false)) {
                if (prefs.contains("document")) {
                    val savedId = prefs.getLong("document", 0)
                    store.documents().firstOrNull { it.id == savedId }?.let {
                        store.setLastPage(it.id, prefs.getInt("page", 0).coerceIn(0, it.pageCount - 1))
                    }
                }
                prefs.edit().putBoolean("libraryMigrated", true).apply()
            }
            store.library()
        }, onError = { loadFailed = true }) { items ->
            renderLibrary(items)
            if (restore != null && !awaitingPicker && deferredResult == null) {
                val doc = items.documents.firstOrNull { it.id == restore.documentId }
                if (doc != null) showDocument(doc, restore.index)
            }
        }
    }

    private data class LoadedDocument(
        val document: DocumentRef, val sizes: List<PageSize>, val index: Int,
        val marks: List<InkMark>, val background: Bitmap?,
    )

    private val previewWidth get() = if (pad.width > 0) pad.width else resources.displayMetrics.widthPixels

    private fun readDocument(doc: DocumentRef, index: Int, viewWidth: Int): LoadedDocument {
        val sizes = documents.pageSizes(doc)
        val safeIndex = index.coerceIn(sizes.indices)
        val marks = store.load(PageKey(doc.id, safeIndex))
        val background = documents.preview(doc, safeIndex, viewWidth).background
        store.setLastPage(doc.id, safeIndex)
        return LoadedDocument(doc.copy(lastPage = safeIndex), sizes, safeIndex, marks, background)
    }

    private fun installDocument(loaded: LoadedDocument) {
        pageLoaded = false
        document = loaded.document
        pad.open(loaded.sizes, loaded.index)
        pad.install(loaded.index, loaded.marks, loaded.background)
        pageIndex = pad.currentPage
        pageLoaded = true
        loadFailed = false
        showEditor(true)
    }

    private fun showDocument(doc: DocumentRef, index: Int) {
        val viewWidth = previewWidth
        work("Memuat halaman…", { readDocument(doc, index, viewWidth) }, done = ::installDocument)
    }

    /** Loads the pages around the viewport one at a time, so a fast swipe never builds up a queue. */
    private fun loadPages() {
        if (!editorVisible || !pageLoaded || !idle() || loadingPage || loadFailed) return
        if (pendingSaves == 0 && !saveFailed) pad.releaseDistantPages()
        val index = pad.missingPage() ?: return
        val doc = document
        val viewWidth = previewWidth
        loadingPage = true
        ScratchStore.worker.execute {
            val result = runCatching {
                store.load(PageKey(doc.id, index)) to documents.preview(doc, index, viewWidth).background
            }
            runOnUiThread {
                if (!isDestroyed) {
                    loadingPage = false
                    if (editorVisible && pageLoaded && document.id == doc.id) {
                        result.onSuccess { (marks, background) -> pad.install(index, marks, background) }
                            .onFailure { loadFailed = true }
                        updateStatus()
                    }
                    loadPages()
                }
            }
        }
    }

    private fun viewportChanged() {
        if (!editorVisible || !pageLoaded) return
        if (pageIndex != pad.currentPage) {
            pageIndex = pad.currentPage
            updateStatus()
        } else updateZoom()
        loadPages()
    }

    private fun storeLastPage() {
        val id = document.id
        val index = pageIndex
        ScratchStore.worker.execute { runCatching { store.setLastPage(id, index) } }
    }

    private fun <T> work(
        label: String,
        action: () -> T,
        onError: (Throwable) -> Unit = { failure ->
            message(if (failure is SecurityException) "Akses ditolak atau dokumen terkunci."
            else "Operasi gagal. Periksa format file atau ruang penyimpanan.")
        },
        done: (T) -> Unit,
    ) {
        check(busy == null)
        busy = label
        updateStatus()
        ScratchStore.worker.execute {
            val result = runCatching(action)
            runOnUiThread {
                if (!isDestroyed) {
                    busy = null
                    result.onSuccess(done).onFailure(onError)
                    updateStatus()
                    if (busy == null) {
                        val deferred = deferredResult
                        deferredResult = null
                        deferred?.invoke()
                    }
                    loadPages()
                }
            }
        }
    }

    private fun showEditor(visible: Boolean) {
        editorVisible = visible
        if (!visible) fullScreen = false
        libraryPane.visibility = if (visible) View.GONE else View.VISIBLE
        editorPane.visibility = if (visible) View.VISIBLE else View.GONE
        applyFullScreen()
    }

    private val fullScreenVisible get() = fullScreen && editorVisible

    private fun toggleFullScreen() {
        if (!editorVisible || pad.hasPendingInk) return
        fullScreen = !fullScreen
        applyFullScreen()
        updateStatus()
    }

    private fun applyFullScreen() {
        val hide = fullScreenVisible
        appHeader.visibility = if (hide) View.GONE else View.VISIBLE
        editorHeader.visibility = if (hide) View.GONE else View.VISIBLE
        zoomControls.visibility = if (hide) View.GONE else View.VISIBLE
        secondaryTools.forEach { it.visibility = if (hide) View.GONE else View.VISIBLE }
        fullScreenToggle.text = if (hide) "Keluar" else "Layar penuh"
        fullScreenToggle.contentDescription = if (hide) "Keluar dari layar penuh" else "Layar penuh"
        refreshCompactStatus()
        updateSystemBars()
    }

    @Suppress("DEPRECATION")
    private fun updateSystemBars() {
        if (Build.VERSION.SDK_INT >= 30) {
            val bars = WindowInsets.Type.statusBars() or WindowInsets.Type.navigationBars()
            window.insetsController?.let { controller ->
                if (fullScreenVisible) {
                    controller.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                    controller.hide(bars)
                } else controller.show(bars)
            }
        } else {
            val hideFlags = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            val decor = window.decorView
            decor.systemUiVisibility = if (fullScreenVisible) decor.systemUiVisibility or hideFlags
            else decor.systemUiVisibility and hideFlags.inv()
        }
        rootView.requestApplyInsets()
    }

    private fun refreshCompactStatus() {
        val visible = fullScreenVisible &&
            (busy != null || saveFailed || loadFailed || awaitingPicker)
        compactStatus.visibility = if (visible) View.VISIBLE else View.GONE
        compactStatus.text = status.text
        compactStatus.isEnabled = status.isEnabled
        compactStatus.setTextColor(status.currentTextColor)
    }

    private fun leaveEditor() {
        if (!canNavigate()) return
        storeLastPage()
        pageLoaded = false
        loadFailed = false
        pad.open(listOf(PageSize()), 0)
        showEditor(false)
        libraryPane.requestFocus()
        reloadLibrary()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(libraryPane.windowToken, 0)
    }

    private fun setFolder(id: Long?) {
        hideKeyboard()
        libraryPanel.clearSearch()
        folderId = id
        renderLibrary(library)
    }

    private fun renderLibrary(value: NotebookLibrary) {
        library = value
        val current = value.folders.firstOrNull { it.id == folderId }
        folderId = current?.id
        libraryHeading.text = current?.let { "Folder: ${it.title}" } ?: "Perpustakaan"
        closeFolder.visibility = if (current == null) View.GONE else View.VISIBLE
        libraryPanel.display(value, folderId)
    }

    private fun reloadLibrary() {
        work("Memuat perpustakaan…", store::library, done = ::renderLibrary)
    }

    private fun appendPage() {
        if (!canNavigate() || document.fileName != null || document.pageCount >= DocumentFiles.MAX_PAGES) return
        val original = document
        work("Menambah halaman…", { store.appendPage(original) }) { updated ->
            document = updated
            pad.addPage(PageSize())
        }
    }

    private fun showPageActions() {
        if (!canNavigate() || !pageLoaded) return
        val entries = ArrayList<Pair<String, () -> Unit>>()
        if (document.pageCount > 1) entries.add("Hapus halaman ini" to ::confirmDeletePage)
        if (fullScreenVisible) {
            entries.add("Zoom" to {
                AlertDialog.Builder(this).setTitle("Zoom")
                    .setItems(arrayOf("Perkecil", "Perbesar", "Pas Halaman")) { _, index ->
                        when (index) {
                            0 -> pad.changeZoom(0.8f)
                            1 -> pad.changeZoom(1.25f)
                            2 -> pad.fitPage()
                        }
                    }.show()
            })
            entries.add("Ekspor" to ::showExportChoices)
            entries.add("Perpustakaan" to ::leaveEditor)
        }
        if (entries.isEmpty()) {
            message("Satu halaman harus tetap ada.")
            return
        }
        AlertDialog.Builder(this).setTitle("Halaman ${pageIndex + 1}/${document.pageCount}")
            .setItems(entries.map { it.first }.toTypedArray()) { _, index -> entries[index].second() }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun confirmDeletePage() {
        if (!canNavigate() || document.pageCount <= 1) return
        val current = document
        val index = pageIndex
        confirmDelete("Hapus halaman ${index + 1}?", "Halaman ini dan semua coretannya akan dihapus.") {
            val viewWidth = previewWidth
            work("Menghapus halaman…", {
                val neighbor = if (index < current.pageCount - 1) index + 1 else index - 1
                val marks = store.load(PageKey(current.id, neighbor))
                val background = documents.preview(current, neighbor, viewWidth).background
                val sizes = documents.pageSizes(current).filterIndexed { page, _ -> page != index }
                val updated = store.deletePage(current, index)
                LoadedDocument(updated, sizes, updated.lastPage, marks, background)
            }, done = ::installDocument)
        }
    }

    private fun createBook() {
        if (!canNavigate()) return
        askTitle("Buku baru") { title ->
            val folder = folderId
            work("Membuat buku…", { store.addDocument(title, null, 1, folder) }) { showDocument(it, 0) }
        }
    }

    private fun createFolder() {
        if (!canNavigate()) return
        askTitle("Folder baru") { title ->
            work("Membuat folder…", {
                val id = store.addFolder(title)
                id to store.library()
            }) { (id, items) ->
                libraryPanel.clearSearch()
                folderId = id
                renderLibrary(items)
            }
        }
    }

    private fun showFolderActions(folder: NoteFolder) {
        if (!canNavigate()) return
        AlertDialog.Builder(this).setTitle(folder.title)
            .setItems(arrayOf("Ganti nama", "Hapus folder")) { _, index ->
                if (index == 0) askTitle("Nama folder", folder.title) { title ->
                    changeLibrary { store.renameFolder(folder.id, title) }
                } else confirmDelete("Hapus folder?", "Folder hanya bisa dihapus jika kosong.") {
                    work("Menghapus folder…", {
                        val deleted = store.deleteEmptyFolder(folder.id)
                        deleted to store.library()
                    }) { (deleted, items) ->
                        if (!deleted) message("Pindahkan isi folder sebelum menghapusnya.")
                        renderLibrary(items)
                    }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun showDocumentActions(doc: DocumentRef) {
        if (!canNavigate()) return
        AlertDialog.Builder(this).setTitle(doc.title)
            .setItems(arrayOf("Ganti judul", "Pindah ke folder", "Hapus")) { _, index ->
                when (index) {
                    0 -> askTitle("Judul dokumen", doc.title) { title ->
                        changeLibrary { store.renameDocument(doc.id, title) }
                    }
                    1 -> {
                        val folders = library.folders
                        val labels = listOf("Tanpa folder") + folders.map { it.title }
                        choose("Pindah ke folder", labels.toTypedArray(),
                            folders.indexOfFirst { it.id == doc.folderId } + 1,
                        ) { choice -> changeLibrary { store.moveDocument(doc.id, folders.getOrNull(choice - 1)?.id) } }
                    }
                    2 -> confirmDelete("Hapus dokumen?", "Semua halaman dan coretan pada dokumen ini akan dihapus.") {
                        changeLibrary { documents.delete(doc) }
                    }
                }
            }.setNegativeButton("Batal", null).show()
    }

    private fun changeLibrary(action: () -> Unit) {
        work("Memperbarui perpustakaan…", { action(); store.library() }, done = ::renderLibrary)
    }

    private fun confirmDelete(title: String, detail: String, action: () -> Unit) {
        AlertDialog.Builder(this).setTitle(title).setMessage(detail).setNegativeButton("Batal", null)
            .setPositiveButton("Hapus") { _, _ -> if (canNavigate()) action() }.show()
    }

    private fun askTitle(title: String, value: String = "", done: (String) -> Unit) {
        val input = EditText(this).apply {
            hint = "Judul"
            setSingleLine()
            filters = arrayOf(InputFilter.LengthFilter(100))
            setText(value)
            setSelection(length())
        }
        val dialog = AlertDialog.Builder(this).setTitle(title).setView(input)
            .setNegativeButton("Batal", null).setPositiveButton("Simpan", null).create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isEmpty()) input.error = "Isi judul dulu."
                else if (canNavigate()) {
                    dialog.dismiss()
                    done(name)
                }
            }
        }
        dialog.show()
    }

    private fun showImportChoices() {
        if (!canNavigate()) return
        AlertDialog.Builder(this).setTitle("Impor dokumen")
            .setItems(arrayOf("PDF", "PowerPoint (layout slide)", "Word (teks)")) { _, index ->
                when (index) {
                    0 -> openPdfPicker()
                    1 -> if (SlideConversion(this).isAvailable()) {
                        openPicker(
                            Intent(Intent.ACTION_OPEN_DOCUMENT).setType("*/*")
                                .putExtra(Intent.EXTRA_MIME_TYPES, PRESENTATION_TYPES),
                            IMPORT_DOCUMENT,
                        )
                    } else AlertDialog.Builder(this)
                        .setTitle("Butuh Konverter PenaRingan")
                        .setMessage("Pasang APK pendamping Konverter PenaRingan sekali untuk mengimpor PPT dan PPTX. Jika kamu sudah punya PDF dari slide tersebut, kamu bisa langsung mengimpornya.")
                        .setNegativeButton("Tutup", null)
                        .setPositiveButton("Impor PDF") { _, _ -> openPdfPicker() }
                        .show()
                    2 -> openPicker(
                        Intent(Intent.ACTION_OPEN_DOCUMENT).setType(WORD_MIME), IMPORT_DOCUMENT,
                    )
                }
            }.setNegativeButton("Batal", null)
            .show()
    }

    private fun openPdfPicker() = openPicker(
        Intent(Intent.ACTION_OPEN_DOCUMENT).setType("application/pdf"), IMPORT_DOCUMENT,
    )

    private fun showExportChoices() {
        if (!canNavigate() || !pageLoaded) return
        val key = pageKey
        AlertDialog.Builder(this).setTitle("Ekspor dengan coretan")
            .setItems(arrayOf("PDF · semua halaman", "PNG · halaman ini")) { _, index ->
                val format = if (index == 0) ExportFormat.PDF else ExportFormat.PNG
                val safeTitle = document.title.replace(Regex("[\\\\/:*?\"<>|]"), "_").take(100)
                val name = if (format == ExportFormat.PNG) "$safeTitle-${key.index + 1}" else safeTitle
                exportKey = key
                openPicker(
                    Intent(Intent.ACTION_CREATE_DOCUMENT).setType(format.mime)
                        .putExtra(Intent.EXTRA_TITLE, "$name.${format.extension}"),
                    if (format == ExportFormat.PDF) EXPORT_PDF else EXPORT_PNG,
                )
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    @Suppress("DEPRECATION")
    private fun openPicker(intent: Intent, code: Int) {
        if (!canNavigate()) return
        try {
            startActivityForResult(
                intent.addCategory(Intent.CATEGORY_OPENABLE).putExtra(Intent.EXTRA_LOCAL_ONLY, true),
                code,
            )
            awaitingPicker = true
            updateStatus()
        } catch (_: android.content.ActivityNotFoundException) {
            exportKey = null
            message("Pemilih file Android tidak tersedia.")
        }
    }

    @Deprecated("Uses the framework document picker.")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode !in IMPORT_DOCUMENT..EXPORT_PNG) return
        awaitingPicker = false
        val key = exportKey
        exportKey = null
        val uri = data?.data
        if (resultCode == RESULT_OK && uri != null) {
            val run = {
                if (requestCode == IMPORT_DOCUMENT) importDocument(uri)
                else if (key != null) exportDocument(key, if (requestCode == EXPORT_PDF) ExportFormat.PDF else ExportFormat.PNG, uri)
            }
            if (busy == null) run() else deferredResult = run
        }
        updateStatus()
    }

    private fun importDocument(uri: Uri) {
        val folder = folderId
        val token = AtomicBoolean()
        cancelTransfer = token
        work("Mengimpor dokumen…", { documents.import(uri, folder, cancelled = token::get) }, onError = { failure ->
            cancelTransfer = null
            val detail = when (failure) {
                is CancellationException -> "Impor dibatalkan."
                is SecurityException -> "File terkunci atau tidak dapat diakses."
                is java.io.IOException -> failure.message?.take(150) ?: "File tidak dapat dibaca."
                else -> "File rusak atau formatnya tidak didukung."
            }
            if (failure is CancellationException) message(detail)
            else AlertDialog.Builder(this).setTitle("Impor gagal").setMessage(detail)
                .setNegativeButton("Tutup", null)
                .setPositiveButton("Impor PDF") { _, _ -> openPdfPicker() }.show()
        }) { doc ->
            cancelTransfer = null
            showDocument(doc, 0)
        }
    }

    private fun exportDocument(key: PageKey, format: ExportFormat, uri: Uri) {
        val token = AtomicBoolean()
        cancelTransfer = token
        val title = format.extension.uppercase()
        work("Mengekspor $title", {
            val doc = store.documents().first { it.id == key.documentId }
            documents.export(doc, key.index, format, uri, token::get) { page, count ->
                runOnUiThread {
                    if (!isDestroyed && cancelTransfer === token) {
                        busy = "Ekspor $title $page/$count"
                        updateStatus()
                    }
                }
            }
        }, onError = {
            cancelTransfer = null
            message(if (it is CancellationException) "Ekspor dibatalkan." else "File gagal diekspor.")
        }) {
            cancelTransfer = null
            message("File $title tersimpan.")
        }
    }

    private fun save(key: PageKey, retry: Boolean = false, action: () -> Unit) {
        pendingSaves++
        updateStatus()
        ScratchStore.worker.execute {
            val succeeded = runCatching(action).isSuccess
            runOnUiThread {
                if (!isDestroyed) {
                    pendingSaves--
                    if (!succeeded) failedSaves.add(key)
                    else if (retry) failedSaves.remove(key)
                    updateStatus()
                    loadPages()
                }
            }
        }
    }

    private fun updateStatus() {
        pad.ready = editorVisible && pageLoaded && idle()
        status.text = when {
            cancelTransfer?.get() == true -> "Membatalkan…"
            cancelTransfer != null -> "$busy · Batal"
            busy != null -> busy
            loadFailed -> "Gagal memuat · Ulangi"
            !editorVisible -> ""
            !pageLoaded -> "Memuat…"
            pendingSaves > 0 -> "Menyimpan…"
            saveFailed -> "Gagal menyimpan · Ulangi"
            else -> "Tersimpan di perangkat"
        }
        status.isEnabled = cancelTransfer?.get() == false ||
            (idle() && (loadFailed || (saveFailed && pendingSaves == 0)))
        status.setTextColor(if (loadFailed || saveFailed) 0xffa1312b.toInt() else MUTED)
        refreshCompactStatus()
        enabled(undo, pad.ready && pad.canUndo)
        enabled(clear, pad.ready && pad.hasMarks)
        enabled(lasso, pad.ready)
        val canSwitch = idle() && pendingSaves == 0 && !saveFailed
        enabled(shelf, canSwitch)
        enabled(imports, canSwitch)
        enabled(newBook, canSwitch)
        enabled(newFolder, canSwitch)
        libraryPanel.setUsable(canSwitch)
        enabled(export, canSwitch && pageLoaded)
        enabled(pageActions, canSwitch && pageLoaded)
        enabled(previous, pad.ready && pageIndex > 0)
        enabled(next, pad.ready && pageIndex + 1 < document.pageCount)
        addPage.visibility = if (document.fileName == null) View.VISIBLE else View.GONE
        enabled(addPage, canSwitch && pageLoaded && document.pageCount < DocumentFiles.MAX_PAGES)
        documentTitle.text = document.title
        lasso.text = pad.tool.label
        val pageText = when (pad.tool) {
            InkTool.PEN -> R.string.page_count
            InkTool.LINE -> R.string.page_count_line
            InkTool.DELETE -> R.string.page_count_lasso_delete
            InkTool.MOVE -> R.string.page_count_lasso_move
        }
        pageNumber.text = getString(pageText, pageIndex + 1, document.pageCount)
        updateZoom()
    }

    private fun updateZoom() {
        val value = getString(R.string.zoom_percentage, (pad.zoom * 100).roundToInt())
        if (zoomLevel.text != value) zoomLevel.text = value
        enabled(zoomOut, pad.ready && pad.canZoomOut)
        enabled(zoomIn, pad.ready && pad.canZoomIn)
        enabled(fit, pad.ready)
    }

    private fun enabled(view: View, on: Boolean) {
        view.isEnabled = on
        view.alpha = if (on) 1f else 0.45f
    }

    private fun idle() = busy == null && !awaitingPicker

    private fun canNavigate() = idle() && pendingSaves == 0 && !saveFailed && !pad.hasPendingInk

    private fun message(text: String, long: Boolean = false) {
        android.widget.Toast.makeText(this, text, if (long) android.widget.Toast.LENGTH_LONG else android.widget.Toast.LENGTH_SHORT).show()
    }

    private fun updatePen() {
        pad.setPen(COLORS[colorIndex], WIDTHS[widthIndex])
        getSharedPreferences("pen", MODE_PRIVATE).edit()
            .putInt("color", colorIndex).putInt("width", widthIndex).apply()
    }

    private fun confirmClear() {
        if (!idle() || pad.hasPendingInk) return
        // The pages may still be gliding behind the dialog, so act on the page it names.
        val page = pageIndex
        AlertDialog.Builder(this)
            .setTitle("Hapus coretan di halaman ${page + 1}?")
            .setMessage("Semua coretan di halaman ${page + 1} akan dihapus.")
            .setNegativeButton("Batal", null)
            .setPositiveButton("Kosongkan") { _, _ ->
                pad.clear(page)
            }.show()
    }

    private fun choose(title: String, labels: Array<String>, selected: Int, onSelect: (Int) -> Unit) {
        AlertDialog.Builder(this).setTitle(title)
            .setSingleChoiceItems(labels, selected) { dialog, index ->
                onSelect(index)
                dialog.dismiss()
            }
            .setNegativeButton("Batal", null)
            .show()
    }

    private fun label(text: String, size: Int) = TextView(this).apply {
        this.text = text
        textSize = size.toFloat()
        setTextColor(INK)
    }

    private fun control(text: String, action: () -> Unit) = label(text, 14).apply {
        gravity = Gravity.CENTER
        minHeight = dp(48)
        minWidth = dp(48)
        setPadding(dp(10), 0, dp(10), 0)
        setTextColor(ACCENT)
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        background = GradientDrawable().apply {
            cornerRadius = dp(10).toFloat()
            setColor(SHELL)
        }
        foreground = android.graphics.drawable.RippleDrawable(
            android.content.res.ColorStateList.valueOf(0x213a604f), null, null,
        )
        setOnClickListener { action() }
        isFocusable = true
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).roundToInt()

    private companion object {
        private const val IMPORT_DOCUMENT = 200
        private const val EXPORT_PDF = 201
        private const val EXPORT_PNG = 202
        private const val WORD_MIME = "application/vnd.openxmlformats-officedocument.wordprocessingml.document"
        private val PRESENTATION_TYPES = arrayOf(
            "application/vnd.ms-powerpoint",
            "application/vnd.openxmlformats-officedocument.presentationml.presentation",
        )
        private val SHELL = 0xfffcfaf5.toInt()
        private val DESK = 0xffe4e9df.toInt()
        private val INK = 0xff202322.toInt()
        private val ACCENT = 0xff284d3e.toInt()
        private val MUTED = 0xff526459.toInt()
        private val COLORS = intArrayOf(
            INK, 0xff21579a.toInt(), 0xffa52e36.toInt(), 0xff287146.toInt(),
            0xff6c4193.toInt(), 0xff545c64.toInt(),
        )
        private val COLOR_NAMES = arrayOf("Hitam", "Biru", "Merah", "Hijau", "Ungu", "Abu-abu")
        private val WIDTHS = floatArrayOf(1.3f, 2.1f, 3.6f)
        private val WIDTH_NAMES = arrayOf("Tipis", "Sedang", "Tebal")
    }
}
