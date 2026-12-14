package app.penaringan

import android.content.Context
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.BaseAdapter
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.TextView

internal class LibraryPanel(context: Context) : LinearLayout(context) {
    private sealed interface Row {
        data class Folder(val item: NoteFolder, val documentCount: Int) : Row
        data class Document(val item: DocumentRef, val place: String?) : Row
    }

    private val adapter = Rows()
    private val search = EditText(context).apply {
        hint = "Cari judul"
        contentDescription = "Cari judul catatan"
        setSingleLine()
    }
    private val empty = TextView(context).apply {
        gravity = Gravity.CENTER
        setPadding(dp(16), dp(12), dp(16), dp(12))
    }
    private val list = ListView(context)
    private var items = NotebookLibrary(emptyList(), emptyList())
    private var currentFolder: Long? = null
    private var usable = true

    var openFolder: (NoteFolder) -> Unit = {}
    var openDocument: (DocumentRef) -> Unit = {}
    var manageFolder: (NoteFolder) -> Unit = {}
    var manageDocument: (DocumentRef) -> Unit = {}

    init {
        orientation = VERTICAL
        setPadding(dp(12), 0, dp(12), 0)
        addView(search, LayoutParams(-1, dp(52)))
        val content = FrameLayout(context).apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -1))
        }
        addView(content, LayoutParams(-1, 0, 1f))
        list.adapter = adapter
        list.emptyView = empty
        list.setOnItemClickListener { _, _, position, _ ->
            if (!usable) return@setOnItemClickListener
            when (val row = adapter.getItem(position)) {
                is Row.Folder -> openFolder(row.item)
                is Row.Document -> openDocument(row.item)
            }
        }
        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) { render() }
            override fun afterTextChanged(s: Editable?) = Unit
        })
    }

    fun display(value: NotebookLibrary, folderId: Long?) {
        items = value
        currentFolder = folderId
        render()
    }

    fun clearSearch() {
        if (search.length() != 0) search.text.clear()
        search.clearFocus()
    }

    fun setUsable(value: Boolean) {
        usable = value
        search.isEnabled = value
    }

    private fun render() {
        val query = search.text.toString().trim()
        val folders = items.folders.associateBy { it.id }
        adapter.items = buildList {
            if (currentFolder == null && query.isEmpty()) {
                items.folders.forEach { folder -> add(Row.Folder(folder, items.documents.count { it.folderId == folder.id })) }
            }
            // A document lives in one place. Only a search from the top level also looks inside folders.
            val searchEverywhere = currentFolder == null && query.isNotEmpty()
            items.documents.forEach { doc ->
                if ((searchEverywhere || currentFolder == doc.folderId) && doc.title.contains(query, ignoreCase = true)) {
                    add(Row.Document(doc, if (searchEverywhere) folders[doc.folderId]?.title else null))
                }
            }
        }
        empty.text = when {
            query.isNotEmpty() -> "Tidak ada judul yang cocok."
            currentFolder != null -> "Folder ini kosong."
            else -> "Belum ada catatan."
        }
        adapter.notifyDataSetChanged()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + 0.5f).toInt()

    private inner class Rows : BaseAdapter() {
        var items = emptyList<Row>()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val line = recycled as? LibraryRow ?: LibraryRow()
            when (val row = getItem(position)) {
                is Row.Folder -> {
                    line.title.text = row.item.title
                    line.detail.text = context.getString(R.string.folder_detail, row.documentCount)
                    line.menu.contentDescription = "Kelola folder ${row.item.title}"
                    line.menu.setOnClickListener { if (usable) manageFolder(row.item) }
                }
                is Row.Document -> {
                    line.title.text = row.item.title
                    val kind = if (row.item.fileName == null) "Buku" else "Dokumen impor"
                    line.detail.text = listOfNotNull(kind, "${row.item.pageCount} halaman", row.place).joinToString(" · ")
                    line.menu.contentDescription = "Kelola ${row.item.title}"
                    line.menu.setOnClickListener { if (usable) manageDocument(row.item) }
                }
            }
            return line
        }
    }

    private inner class LibraryRow : LinearLayout(context) {
        val title = TextView(context).apply { textSize = 17f }
        val detail = TextView(context).apply { textSize = 12f }
        val menu = TextView(context).apply {
            text = "⋮"
            textSize = 24f
            gravity = Gravity.CENTER
            isFocusable = true
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(64)
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(dp(10), dp(8), dp(8), dp(8))
                addView(title)
                addView(detail)
            }, LayoutParams(0, -2, 1f))
            addView(menu, LayoutParams(dp(56), dp(52)))
        }
    }
}
