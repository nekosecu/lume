package tv.lume.launcher

import android.content.Context
import android.graphics.Rect
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.leanback.widget.BaseGridView
import androidx.leanback.widget.HorizontalGridView
import androidx.leanback.widget.VerticalGridView
import androidx.recyclerview.widget.RecyclerView

sealed interface Item {
    data class Film(val title: Title) : Item
    data class App(val app: AppEntry) : Item
    data object AllApps : Item
    /** Stands in for a title that hasn't loaded; keeps the row its proper size and focusable. */
    data object Loading : Item
}

/** One line of a page. [tiles] rows are a fixed line of the apps grid; the others scroll sideways. */
data class Row(val id: String, val title: String?, val items: List<Item>, val source: Source? = null, val tiles: Boolean = false, val hint: String? = null) {
    val isApps get() = source == null && items.firstOrNull().let { it is Item.App || it is Item.AllApps }
}

/**
 * A page of rows. The focused row always rests at the top of the page, just under the details.
 *
 * Two rules keep the picture still. Every row has its final height before its contents arrive, and new
 * contents are written into the cards already there, so a refresh can't move the page, take the focus
 * away or leave an old card behind. And a row the user is on is not changed under their hands: it
 * picks up the new list when they leave it.
 */
class RowsPage(context: Context, private val listener: Listener) : VerticalGridView(context) {
    interface Listener {
        fun onFocus(item: Item)
        fun onClick(item: Item)
        fun onLongClick(item: Item)
        fun onNeeded(source: Source)
    }

    private val m = context.metrics()
    private val prefs = Prefs(context)
    private val allAppsIcon by lazy { drawIcon(context, R.drawable.ic_apps) }
    private var rows: List<Row> = emptyList()
    private val lines = Lines()
    private val cardPool = RecyclerView.RecycledViewPool().apply { setMaxRecycledViews(FILM, 24); setMaxRecycledViews(APP, 12) }

    /** Which card each row was last on, for rows that have been scrolled off and built again. */
    private val positions = HashMap<String, Int>()
    private var lastColumn = 0

    /** The package of the app being moved along its row, if any. */
    var moving: String? = null
        set(value) { field = value; eachCard { card, item -> (card as? AppCard)?.moving(value != null && (item as? Item.App)?.app?.pkg == value) } }

    init {
        itemAnimator = null
        overScrollMode = OVER_SCROLL_NEVER
        clipToPadding = false
        windowAlignment = BaseGridView.WINDOW_ALIGN_NO_EDGE
        windowAlignmentOffset = 0
        windowAlignmentOffsetPercent = BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED
        itemAlignmentOffset = 0
        itemAlignmentOffsetPercent = BaseGridView.ITEM_ALIGN_OFFSET_PERCENT_DISABLED
        adapter = lines
        addOnScrollListener(object : OnScrollListener() {
            override fun onScrolled(recyclerView: RecyclerView, dx: Int, dy: Int) = fadePassed()
        })
        addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fadePassed() }
    }

    /**
     * One press is one row, however quick. The grid on its own drops presses that come while it is still
     * sliding, so the row to go to is counted here and the slide is redirected to it.
     */
    override fun focusSearch(focused: View?, direction: Int): View? {
        val step = when (direction) { FOCUS_UP -> -1; FOCUS_DOWN -> 1; else -> return focused }
        val here = selectedPosition.coerceAtLeast(0)
        val arrived = focused != null && findContainingItemView(focused)?.let(::getChildAdapterPosition) == here
        val next = here + step
        return when {
            next >= rows.size -> focused
            // Leaves the page for the menu, but only from the first row itself, not from on the way to it.
            next < 0 -> if (arrived) (parent as? ViewGroup)?.focusSearch(focused, direction) else line(0)?.target() ?: focused
            else -> line(next)?.takeIf { arrived }?.target() ?: focused.also { setSelectedPositionSmooth(next) }
        }
    }

    /** Asked when the page itself has the focus: its card has slid away and the next isn't there yet. */
    override fun focusSearch(direction: Int): View? = focusSearch(this, direction)

    /**
     * A press to the side while the page slides to another row counts for that row, not for the one it is
     * leaving, which would pull the page back. True if it was dealt with here.
     */
    private fun sideways(from: HorizontalGridView, step: Int): Boolean {
        val row = rows.getOrNull(selectedPosition) ?: return false
        val there = line(selectedPosition)
        if (there?.list === from) return false
        val now = there?.list?.selectedPosition ?: positions[row.id] ?: 0
        val next = (now + step).coerceIn(0, (row.items.size - 1).coerceAtLeast(0))
        positions[row.id] = next
        there?.list?.selectedPosition = next
        return true
    }

    private fun line(position: Int) = layoutManager?.findViewByPosition(position) as? LineView

    /** Rows leaving over the top fade out rather than being cut off by the edge of the page. */
    private fun fadePassed() {
        for (i in 0 until childCount) {
            val row = getChildAt(i)
            val gone = -row.top / (row.height * 0.6f).coerceAtLeast(1f)
            row.alpha = (1f - gone).coerceIn(0f, 1f)
        }
    }

    fun submit(next: List<Row>) {
        val old = rows
        // Rows keep their place unless the page itself was rearranged.
        if (old.map { it.id to it.tiles } != next.map { it.id to it.tiles } || old.map { it.title == null } != next.map { it.title == null }) {
            rows = next
            val common = minOf(old.size, next.size)
            if (selectedPosition >= next.size && next.isNotEmpty()) selectedPosition = next.size - 1
            lines.notifyItemRangeChanged(0, common, REFILL)
            if (next.size > old.size) lines.notifyItemRangeInserted(common, next.size - old.size)
            else if (next.size < old.size) lines.notifyItemRangeRemoved(common, old.size - next.size)
            return
        }
        rows = next
        for (i in next.indices) if (old[i] != next[i]) (findViewHolderForAdapterPosition(i) as? Line)?.refill(next[i])
            ?: lines.notifyItemChanged(i, REFILL)
    }

    fun row(id: String): Row? = rows.firstOrNull { it.id == id }

    /** Sources of the rows near the screen: the ones worth keeping fresh. */
    fun sources(): List<Source> = (0 until childCount).mapNotNull { (getChildViewHolder(getChildAt(it)) as? Line)?.row?.source }

    fun focusedItem(): Item? {
        val card = findFocus() ?: return null
        return (0 until childCount).firstNotNullOfOrNull { i -> (getChildViewHolder(getChildAt(i)) as? Line)?.itemOf(card) }
    }

    /** The id of the row with the focus. */
    fun focusedRow(): String? = rows.getOrNull(selectedPosition)?.id

    /** Puts every row back at its start and the page at its first row. */
    fun reset() {
        positions.clear()
        lastColumn = 0
        for (i in 0 until childCount) (getChildViewHolder(getChildAt(i)) as? Line)?.toStart()
        selectedPosition = 0
    }

    val atTop get() = selectedPosition <= 0

    /** Selects a card in a sideways row, wherever it now is. */
    fun select(rowId: String, position: Int) {
        val i = rows.indexOfFirst { it.id == rowId }
        (findViewHolderForAdapterPosition(i) as? Line)?.list?.selectedPosition = position
        positions[rowId] = position
    }

    fun eachCard(action: (Card, Item?) -> Unit) {
        for (i in 0 until childCount) (getChildViewHolder(getChildAt(i)) as? Line)?.eachCard(action)
    }

    private inner class Lines : RecyclerView.Adapter<Line>() {
        override fun getItemCount() = rows.size
        override fun getItemViewType(position: Int) = rows[position].let { r ->
            when { r.tiles && r.title != null -> 3; r.tiles -> 2; r.isApps -> 1; else -> 0 }
        }
        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) = Line(LineView(parent.context, viewType))
        override fun onBindViewHolder(holder: Line, position: Int) = holder.bind(rows[position])
        override fun onBindViewHolder(holder: Line, position: Int, payloads: MutableList<Any>) =
            if (payloads.isEmpty() || holder.row?.id != rows[position].id) holder.bind(rows[position]) else holder.refill(rows[position])
        override fun onViewAttachedToWindow(holder: Line) { holder.row?.source?.let(listener::onNeeded) }
        override fun onViewRecycled(holder: Line) = holder.remember()
    }

    /** The heading and the cards. Its height depends on the kind of row only, never on what is in it. */
    private inner class LineView(context: Context, type: Int) : LinearLayout(context) {
        val heading = TextView(context).apply {
            setTextColor(Look.TEXT); textSize = 16f; typeface = Look.medium
            gravity = Gravity.CENTER_VERTICAL; isSingleLine = true; includeFontPadding = false
            setPadding(dp(m.marginX), 0, dp(m.marginX), 0)
        }
        private val side = dp(m.marginX) - Card.ringSpace(context)
        private val cardsHeight = dp(if (type == 0) m.posterHeight + m.focusPad * 2 else m.tileRow)

        val list: HorizontalGridView? = if (type >= 2) null else object : HorizontalGridView(context) {
            // Up and down belong to the page, even while this row is still sliding sideways.
            override fun focusSearch(focused: View?, direction: Int): View? =
                if (direction == FOCUS_UP || direction == FOCUS_DOWN) this@RowsPage.focusSearch(focused, direction)
                else if (sideways(this, if (direction == FOCUS_RIGHT) 1 else -1)) focused
                else super.focusSearch(focused, direction)
        }.apply {
            itemAnimator = null
            overScrollMode = OVER_SCROLL_NEVER
            setHasFixedSize(true)
            clipToPadding = false
            clipChildren = false
            setRowHeight(ViewGroup.LayoutParams.WRAP_CONTENT)
            setPadding(side, dp(m.focusPad) - Card.ringSpace(context), side, 0)
            horizontalSpacing = dp(m.gap) - Card.ringSpace(context) * 2
            windowAlignment = BaseGridView.WINDOW_ALIGN_BOTH_EDGE
            windowAlignmentOffset = side
            windowAlignmentOffsetPercent = BaseGridView.WINDOW_ALIGN_OFFSET_PERCENT_DISABLED
            itemAlignmentOffset = 0
            itemAlignmentOffsetPercent = BaseGridView.ITEM_ALIGN_OFFSET_PERCENT_DISABLED
            setRecycledViewPool(cardPool)
        }

        val tiles: List<AppCard> = if (type < 2) emptyList() else List(m.columns) { appCard(context) }

        init {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
            layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            if (type != 2) addView(heading, LayoutParams(LayoutParams.MATCH_PARENT, dp(m.rowTitle)))
            if (list != null) addView(list, LayoutParams(LayoutParams.MATCH_PARENT, cardsHeight))
            else addView(LinearLayout(context).apply {
                clipChildren = false; clipToPadding = false
                setPadding(side, dp(m.focusPad) - Card.ringSpace(context), side, 0)
                tiles.forEachIndexed { i, card ->
                    addView(card, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        if (i > 0) marginStart = dp(m.gap) - Card.ringSpace(context) * 2
                    })
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, cardsHeight))
        }

        /** Arriving on a line of the grid lands in the same column as the line before. */
        override fun onRequestFocusInDescendants(direction: Int, previous: Rect?): Boolean {
            if (list != null) return super.onRequestFocusInDescendants(direction, previous)
            val shown = tiles.count { it.visibility == View.VISIBLE }
            return shown > 0 && tiles[lastColumn.coerceIn(0, shown - 1)].requestFocus()
        }

        /** The card that gets the focus when this row does. */
        fun target(): View? = if (list != null) list.layoutManager?.findViewByPosition(list.selectedPosition.coerceAtLeast(0))
            else tiles.lastOrNull { it.visibility == View.VISIBLE && tiles.indexOf(it) <= lastColumn }

        /** Left and right stay on the line. */
        override fun focusSearch(focused: View, direction: Int): View? {
            val at = tiles.indexOf(focused)
            if (at < 0 || direction != FOCUS_LEFT && direction != FOCUS_RIGHT) return super.focusSearch(focused, direction)
            return tiles.getOrNull(at + if (direction == FOCUS_RIGHT) 1 else -1)?.takeIf { it.visibility == View.VISIBLE } ?: focused
        }
    }

    private fun appCard(context: Context) = AppCard(context, dp(m.tileWidth), dp(m.tileHeight), dp(m.labelHeight))

    private inner class Line(private val view: LineView) : RecyclerView.ViewHolder(view) {
        var row: Row? = null
            private set
        val list get() = view.list
        private val cards = Cards()
        /** A newer list, held back while the user is on this row. */
        private var next: Row? = null

        init {
            view.list?.adapter = cards
            view.tiles.forEachIndexed { i, card ->
                card.setOnFocusChangeListener { _, has -> if (has) { lastColumn = i; row?.items?.getOrNull(i)?.let(listener::onFocus) } }
                card.setOnClickListener { row?.items?.getOrNull(i)?.let(listener::onClick) }
                card.setOnLongClickListener { row?.items?.getOrNull(i)?.let(listener::onLongClick); true }
            }
        }

        private fun head(value: Row) {
            view.heading.text = if (value.hint == null) value.title else android.text.SpannableStringBuilder(value.title).append("     ").append(
                value.hint, android.text.style.ForegroundColorSpan(Look.faint), 0).apply {
                setSpan(android.text.style.RelativeSizeSpan(0.75f), length - value.hint.length, length, 0)
            }
        }

        fun bind(value: Row) {
            remember()
            next = null
            row = value
            head(value)
            if (view.list == null) return fillTiles(value)
            cards.replace(value.items)
            view.list.selectedPosition = (positions[value.id] ?: 0).coerceIn(0, (value.items.size - 1).coerceAtLeast(0))
        }

        fun refill(value: Row) {
            val current = row
            val loading = current?.items?.all { it == Item.Loading } == true
            if (value.source != null && view.hasFocus() && !loading) { next = value; return }
            row = value
            head(value)
            if (view.list == null) return fillTiles(value)
            cards.replace(value.items)
            // The card under focus shows something new now, so the details above must follow.
            if (view.hasFocus()) view.post { (list?.findFocus())?.let { itemOf(it) }?.let(listener::onFocus) }
        }

        fun applyHeldBack() { next?.takeIf { !view.hasFocus() }?.let { next = null; refill(it) } }

        private fun fillTiles(value: Row) = view.tiles.forEachIndexed { i, card ->
            val app = (value.items.getOrNull(i) as? Item.App)?.app
            card.visibility = if (app == null) View.INVISIBLE else View.VISIBLE
            app?.let(card::bind)
        }

        fun remember() { row?.let { r -> list?.let { positions[r.id] = it.selectedPosition.coerceAtLeast(0) } } }

        fun toStart() { list?.selectedPosition = 0 }

        fun itemOf(card: View): Item? {
            val i = list?.let { if (card.parent === it) it.getChildAdapterPosition(card) else -1 } ?: view.tiles.indexOf(card)
            return row?.items?.getOrNull(i)
        }

        fun eachCard(action: (Card, Item?) -> Unit) {
            val l = list ?: return view.tiles.forEachIndexed { i, c -> if (c.visibility == View.VISIBLE) action(c, row?.items?.getOrNull(i)) }
            for (i in 0 until l.childCount) (l.getChildAt(i) as? Card)?.let { action(it, row?.items?.getOrNull(l.getChildAdapterPosition(it))) }
        }
    }

    override fun requestChildFocus(child: View?, focused: View?) {
        super.requestChildFocus(child, focused)
        post { for (i in 0 until childCount) (getChildViewHolder(getChildAt(i)) as? Line)?.applyHeldBack() }
    }

    private inner class Cards : RecyclerView.Adapter<RecyclerView.ViewHolder>() {
        private var items: List<Item> = emptyList()

        /** Writes the new list into the existing cards; only the length of the row can add or remove any. */
        fun replace(next: List<Item>) {
            val old = items
            if (old == next) return notifyItemRangeChanged(0, next.size, REFILL)
            items = next
            val common = minOf(old.size, next.size)
            notifyItemRangeChanged(0, common, REFILL)
            if (next.size > old.size) notifyItemRangeInserted(common, next.size - common)
            else if (next.size < old.size) notifyItemRangeRemoved(common, old.size - common)
        }

        override fun getItemCount() = items.size
        override fun getItemViewType(position: Int) = if (items[position] is Item.App || items[position] == Item.AllApps) APP else FILM

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
            val card = if (viewType == FILM) PosterCard(parent.context, dp(m.posterWidth), dp(m.posterHeight)) else appCard(parent.context)
            return object : RecyclerView.ViewHolder(card) {}.also { holder ->
                // Asked for at the moment of the press: cards are shared between rows and refilled in place.
                fun item() = (holder.bindingAdapter as? Cards)?.items?.getOrNull(holder.bindingAdapterPosition)
                card.setOnFocusChangeListener { _, has -> if (has) item()?.let(listener::onFocus) }
                card.setOnClickListener { item()?.let(listener::onClick) }
                card.setOnLongClickListener { item()?.let(listener::onLongClick); true }
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
            when (val item = items[position]) {
                is Item.Film -> (holder.itemView as PosterCard).bind(item.title, prefs.showRatings)
                Item.Loading -> (holder.itemView as PosterCard).bind(null, false)
                is Item.App -> (holder.itemView as AppCard).run { bind(item.app); moving(moving == item.app.pkg) }
                Item.AllApps -> (holder.itemView as AppCard).run { bindAllApps(allAppsIcon); moving(false) }
            }
        }

        override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int, payloads: MutableList<Any>) = onBindViewHolder(holder, position)
    }

    private companion object {
        const val FILM = 0
        const val APP = 1
        val REFILL = Any()

        fun drawIcon(context: Context, id: Int): android.graphics.Bitmap {
            val size = context.dp(48)
            val bitmap = android.graphics.Bitmap.createBitmap(size, size, android.graphics.Bitmap.Config.ARGB_8888)
            context.getDrawable(id)!!.apply { setBounds(0, 0, size, size); draw(android.graphics.Canvas(bitmap)) }
            return bitmap
        }
    }
}
