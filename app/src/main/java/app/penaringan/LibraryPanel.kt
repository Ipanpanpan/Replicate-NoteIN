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
import app.penaringan.Ui.dp
import app.penaringan.Ui.rounded

internal class LibraryPanel(context: Context) : LinearLayout(context) {
    private sealed interface Row {
        data class Folder(val item: NoteFolder, val documentCount: Int) : Row
        data class Document(val item: DocumentRef, val place: String?) : Row
    }

    private val adapter = Rows()
    private val search = EditText(context).apply {
        hint = "Cari judul catatan"
        contentDescription = "Cari judul catatan"
        setSingleLine()
        textSize = 15f
        setTextColor(Ui.INK)
        setHintTextColor(Ui.MUTED)
        setPadding(context.dp(16), 0, context.dp(16), 0)
        background = context.rounded(Ui.SURFACE, 14, Ui.OUTLINE)
    }
    private val empty = TextView(context).apply {
        gravity = Gravity.CENTER
        textSize = 15f
        setTextColor(Ui.MUTED)
        setLineSpacing(0f, 1.25f)
        setPadding(context.dp(24), context.dp(12), context.dp(24), context.dp(48))
    }
    private val list = ListView(context).apply {
        divider = null
        dividerHeight = 0
        selector = android.graphics.drawable.ColorDrawable(0)
        clipToPadding = false
        setPadding(0, context.dp(4), 0, context.dp(16))
    }
    private var items = NotebookLibrary(emptyList(), emptyList())
    private var currentFolder: Long? = null
    private var usable = true

    var openFolder: (NoteFolder) -> Unit = {}
    var openDocument: (DocumentRef) -> Unit = {}
    var manageFolder: (NoteFolder) -> Unit = {}
    var manageDocument: (DocumentRef) -> Unit = {}

    init {
        orientation = VERTICAL
        setPadding(context.dp(16), 0, context.dp(16), 0)
        addView(search, LayoutParams(-1, context.dp(48)).apply { bottomMargin = context.dp(8) })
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
            query.isNotEmpty() -> "Tidak ada judul yang cocok dengan “$query”."
            currentFolder != null -> "Folder ini masih kosong.\nKetuk + Buku atau Impor untuk mengisinya."
            else -> "Belum ada catatan.\nKetuk + Buku untuk mulai menulis, atau Impor PDF dan slide."
        }
        adapter.notifyDataSetChanged()
    }

    private inner class Rows : BaseAdapter() {
        var items = emptyList<Row>()
        override fun getCount() = items.size
        override fun getItem(position: Int) = items[position]
        override fun getItemId(position: Int) = position.toLong()

        override fun getView(position: Int, recycled: View?, parent: ViewGroup): View {
            val line = recycled as? LibraryRow ?: LibraryRow()
            when (val row = getItem(position)) {
                is Row.Folder -> {
                    line.badge.show(Badge.Kind.FOLDER, row.item.title)
                    line.title.text = row.item.title
                    line.detail.text = context.getString(R.string.folder_detail, row.documentCount)
                    line.menu.contentDescription = "Kelola folder ${row.item.title}"
                    line.menu.setOnClickListener { if (usable) manageFolder(row.item) }
                }
                is Row.Document -> {
                    val book = row.item.fileName == null
                    line.badge.show(if (book) Badge.Kind.BOOK else Badge.Kind.IMPORTED, row.item.title)
                    line.title.text = row.item.title
                    val kind = if (book) "Buku" else "Dokumen impor"
                    line.detail.text = listOfNotNull(kind, "${row.item.pageCount} halaman", row.place).joinToString(" · ")
                    line.menu.contentDescription = "Kelola ${row.item.title}"
                    line.menu.setOnClickListener { if (usable) manageDocument(row.item) }
                }
            }
            return line
        }
    }

    private inner class LibraryRow : LinearLayout(context) {
        val badge = Badge(context)
        val title = TextView(context).apply {
            textSize = 16f
            setTextColor(Ui.INK)
            typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
            maxLines = 1
            ellipsize = android.text.TextUtils.TruncateAt.END
        }
        val detail = TextView(context).apply {
            textSize = 13f
            setTextColor(Ui.MUTED)
        }
        val menu = TextView(context).apply {
            text = "⋮"
            textSize = 22f
            setTextColor(Ui.MUTED)
            gravity = Gravity.CENTER
            isFocusable = true
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x242f6b52), null, context.rounded(Ui.SURFACE, 24),
            )
        }

        init {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = context.dp(72)
            descendantFocusability = FOCUS_BLOCK_DESCENDANTS
            // Each row is a card, with a gap to the next one.
            val card = context.rounded(Ui.SURFACE, 16, Ui.OUTLINE)
            background = android.graphics.drawable.InsetDrawable(card, 0, context.dp(4), 0, context.dp(4))
            foreground = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(0x182f6b52), null,
                android.graphics.drawable.InsetDrawable(context.rounded(Ui.SURFACE, 16), 0, context.dp(4), 0, context.dp(4)),
            )
            // After the background, which would otherwise replace this padding with its insets.
            setPadding(context.dp(14), context.dp(4), context.dp(4), context.dp(4))
            addView(badge, LayoutParams(context.dp(40), context.dp(40)))
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                setPadding(context.dp(14), context.dp(14), context.dp(8), context.dp(14))
                addView(title)
                addView(detail)
            }, LayoutParams(0, -2, 1f))
            addView(menu, LayoutParams(context.dp(48), context.dp(48)))
        }
    }
}
