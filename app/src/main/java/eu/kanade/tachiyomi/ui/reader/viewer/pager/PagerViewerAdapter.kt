package eu.kanade.tachiyomi.ui.reader.viewer.pager

import android.view.View
import android.view.ViewGroup
import eu.kanade.tachiyomi.ui.reader.model.ChapterTransition
import eu.kanade.tachiyomi.ui.reader.model.InsertPage
import eu.kanade.tachiyomi.ui.reader.model.ReaderChapter
import eu.kanade.tachiyomi.ui.reader.model.ReaderItem
import eu.kanade.tachiyomi.ui.reader.model.ReaderPage
import eu.kanade.tachiyomi.ui.reader.model.ViewerChapters
import eu.kanade.tachiyomi.ui.reader.viewer.calculateChapterGap
import eu.kanade.tachiyomi.util.system.createReaderThemeContext
import eu.kanade.tachiyomi.widget.ViewPagerAdapter
import tachiyomi.core.common.util.system.logcat
import java.util.IdentityHashMap

/**
 * Pager adapter used by this [viewer] to where [ViewerChapters] updates are posted.
 */
class PagerViewerAdapter(private val viewer: PagerViewer) : ViewPagerAdapter() {

    /**
     * Paired list of currently set items.
     */
    var joinedItems: MutableList<Pair<ReaderItem, ReaderItem?>> = mutableListOf()
        private set

    /**
     * Single list of items
     */
    private var subItems: MutableList<ReaderItem> = mutableListOf()

    // A book replacement can reuse both the chapter ID and the page index.
    // Only the original page owns its second half.
    private val splitPages = IdentityHashMap<ReaderPage, InsertPage>()
    private val splitting get() = viewer.config.dualPageSplitActive && !viewer.config.dualPageRotateToFit

    // A jump addresses a physical page. Its provisional spread may change partners
    // several times while nearby bounds arrive. Never use the last drawn page as a request.
    private var requestedImage: ReaderPage.RenderIdentity? = null

    internal fun requestPage(page: ReaderPage) {
        requestedImage = if (viewer.config.doublePages && page.chapter === currentChapter &&
            page !is InsertPage && page.chapter.ownsTurnPage(page)
        ) page.renderIdentity else null
    }

    internal fun onSelectionChanged(position: Int) {
        val image = requestedImage ?: return
        val pair = joinedItems.getOrNull(position)
        if (!viewer.config.doublePages ||
            (pair?.first as? ReaderPage)?.renderIdentity !== image &&
            (pair?.second as? ReaderPage)?.renderIdentity !== image
        ) requestedImage = null
    }

    internal fun waitingForRequestedSecond(second: ReaderPage?, decoded: ReaderPage?): Boolean =
        second != null && second !== decoded && (second.renderIdentity === requestedImage ||
            viewer.activity.viewModel.waitingForServerSecond(second, decoded))

    var nextTransition: ChapterTransition.Next? = null
        private set

    var currentChapter: ReaderChapter? = null
    private var previousChapter: ReaderChapter? = null

    // SY -->

    /** Page used to start the shifted pages */
    var pageToShift: ReaderPage? = null

    /** Varibles used to check if config of the pages have changed */
    private var shifted = viewer.config.shiftDoublePage
    private var doubledUp = viewer.config.doublePages
    internal val returningToSplit: Boolean get() = doubledUp && splitting
    // SY <--

    /**
     * Context that has been wrapped to use the correct theme values based on the
     * current app theme and reader background color
     */
    private var readerThemedContext = viewer.activity.createReaderThemeContext()

    /**
     * Updates this adapter with the given [chapters]. It handles setting a few pages of the
     * next/previous chapter to allow seamless transitions and inverting the pages if the viewer
     * has R2L direction.
     */
    fun setChapters(chapters: ViewerChapters, forceTransition: Boolean) {
        val newItems = mutableListOf<ReaderItem>()

        // Forces chapter transition if there is missing chapters
        val prevHasMissingChapters = calculateChapterGap(chapters.currChapter, chapters.prevChapter) > 0
        val nextHasMissingChapters = calculateChapterGap(chapters.nextChapter, chapters.currChapter) > 0

        // Add previous chapter pages and transition
        chapters.prevChapter?.pages?.let(newItems::addAll)

        // Skip transition page if the chapter is loaded & current page is not a transition page
        if (prevHasMissingChapters || forceTransition || chapters.prevChapter?.state !is ReaderChapter.State.Loaded) {
            newItems.add(ChapterTransition.Prev(chapters.currChapter, chapters.prevChapter))
        }

        if (splitting) {
            splitPages.keys.removeAll { parent ->
                val owner = parent.chapter
                (owner !== chapters.prevChapter && owner !== chapters.currChapter && owner !== chapters.nextChapter) ||
                    owner.pages?.getOrNull(parent.index) !== parent
            }
        } else {
            splitPages.clear()
        }

        // Coming back from the following book enters the last page on its second half.
        // Rebuilding the current book must not jump the reader to its end.
        val selected = joinedItems.getOrNull(viewer.pager.currentItem)?.first
        if (currentChapter !== chapters.currChapter) {
            requestedImage = null
        } else if (!doubledUp && viewer.config.doublePages && selected is ReaderPage) {
            requestPage((selected as? InsertPage)?.parent ?: selected)
        }
        val lastHalf = chapters.currChapter.pages?.lastOrNull()?.let { last ->
            if (currentChapter != null && currentChapter === chapters.nextChapter &&
                (selected === last || selected is ChapterTransition.Prev && selected.to === chapters.currChapter)
            ) splitPages[last] else null
        }
        chapters.currChapter.pages?.forEach { page ->
            newItems.add(page)
            splitPages[page]?.let(newItems::add)
        }

        currentChapter = chapters.currChapter
        previousChapter = chapters.prevChapter

        // Add next chapter transition and pages.
        nextTransition = ChapterTransition.Next(chapters.currChapter, chapters.nextChapter)
            .also {
                if (
                    nextHasMissingChapters ||
                    forceTransition ||
                    chapters.nextChapter?.state !is ReaderChapter.State.Loaded
                ) {
                    newItems.add(it)
                }
            }

        chapters.nextChapter?.pages?.let(newItems::addAll)

        subItems = newItems

        var useSecondPage = false
        if (shifted != viewer.config.shiftDoublePage || (doubledUp != viewer.config.doublePages && doubledUp)) {
            if (shifted && (doubledUp == viewer.config.doublePages)) {
                useSecondPage = true
            }
            shifted = viewer.config.shiftDoublePage
        }
        doubledUp = viewer.config.doublePages
        setJoinedItems(useSecondPage)

        lastHalf?.let(viewer::moveToPage)
    }

    /**
     * Returns the amount of items of the adapter.
     */
    override fun getCount(): Int {
        return joinedItems.size
    }

    override fun destroyView(container: ViewGroup, position: Int, view: View) {
        (view as? PagerPageHolder)?.release()
    }

    /**
     * Creates a new view for the item at the given [position].
     */
    override fun createView(container: ViewGroup, position: Int): View {
        val item = joinedItems[position].first
        val item2 = joinedItems[position].second
        return when (item) {
            is ReaderPage -> PagerPageHolder(readerThemedContext, viewer, item, item2 as? ReaderPage)
            is ChapterTransition -> PagerTransitionHolder(readerThemedContext, viewer, item)
            // SY --> else -> throw NotImplementedError("Holder for ${item.javaClass} not implemented") SY <--
        }
    }

    /**
     * Returns the current position of the given [view] on the adapter.
     */
    override fun getItemPosition(view: Any): Int {
        if (view is PagerPageHolder && view.splitLayout != splitting) return POSITION_NONE
        if (view is PositionableView) {
            val position = joinedItems.indexOf(view.item)
            if (position != -1) {
                return position
            } else {
                // Komiho: 这行原来打的是 "Position for ${view.item} not found"，而 item 的
                // toString 会带出整个章节 URL（ChapterTransition.Prev(from=smb://…/Vol_01.zip,
                // to=null)）—— 排查时极易被读成「找不到这个文件」。
                // 实际含义只是：这个 View 对应的列表项已不在当前数据集里（换章 / 预载完成触发
                // 刷新），于是返回 POSITION_NONE 让 ViewPager 重建它。属于正常流程，与文件
                // 是否存在无关，所以这里只打类型，不再打 URL。
                logcat { "Pager item not in current dataset, rebuild view: ${view.item::class.simpleName}" }
            }
        }
        return POSITION_NONE
    }

    internal fun canSplit(page: ReaderPage): Boolean =
        splitting && page !is InsertPage && !splitPages.containsKey(page) && page.chapter.ownsTurnPage(page) &&
            joinedItems.any { it.first === page }

    /** Only the previous book's actual last page follows this book's first page or its
     * previous-book transition. Numbering restarts at each book, even in one-page books. */
    internal fun entersPreviousBook(from: ReaderItem?, to: ReaderItem): Boolean {
        val previous = previousChapter ?: return false
        if (to !== previous.pages?.lastOrNull()) return false
        return when (from) {
            is ChapterTransition.Prev -> from.from === currentChapter && from.to === previous
            is ReaderPage -> from === currentChapter?.pages?.firstOrNull()
            else -> false
        }
    }

    /** A user going back one slot wants the last half of the previous image.
     * Before its file arrives that image has just one, provisional slot. */
    internal fun unresolvedPrevious(from: ReaderItem?, to: ReaderItem): ReaderPage? {
        if (!splitting || to !is ReaderPage || to is InsertPage || splitPages.containsKey(to) ||
            !to.chapter.ownsTurnPage(to)
        ) return null
        if (entersPreviousBook(from, to)) return to
        if (from !is ReaderPage || from is InsertPage || from.index != to.index + 1 ||
            from.chapter !== currentChapter || to.chapter !== currentChapter || !from.chapter.ownsTurnPage(from)
        ) return null
        return to
    }

    /** Follow the actual slots, including inserts. An undiscovered spread can move
     * the second slot, so never speculate past the adjacent physical image. */
    internal fun secondSplitNeighbour(page: ReaderPage, forward: Boolean): ReaderPage? {
        val chapter = currentChapter ?: return null
        val position = viewer.pager.currentItem
        if (!splitting || joinedItems.getOrNull(position)?.first !== page || !chapter.ownsTurnPage(page)) return null
        val step = if (forward) 1 else -1
        val offset = if (viewer is R2LPagerViewer) -2 * step else 2 * step
        val pair = joinedItems.getOrNull(position + offset) ?: return null
        val target = pair.first as? ReaderPage ?: return null
        return target.takeIf { pair.second == null && it.index == page.index + step && chapter.ownsTurnPage(it) }
    }

    fun onPageSplit(currentPage: ReaderPage, newPage: InsertPage) {
        if (!splitting || newPage.parent !== currentPage || splitPages.containsKey(currentPage)) return
        val currentIndex = joinedItems.indexOfFirst { it.first === currentPage }
        if (currentIndex < 0 || currentPage.chapter.pages?.getOrNull(currentPage.index) !== currentPage) return

        splitPages[currentPage] = newPage
        if (currentPage.chapter !== currentChapter) return

        val placeAtIndex = if (viewer is R2LPagerViewer) currentIndex else currentIndex + 1
        joinedItems.add(placeAtIndex, newPage to null)
        notifyDataSetChanged()
    }

    fun cleanupPageSplit() {
        splitPages.clear()
        val selected = joinedItems.getOrNull(viewer.pager.currentItem)?.first
        val anchor = (selected as? InsertPage)?.parent ?: selected
        subItems.removeAll { it is InsertPage }
        if (!joinedItems.removeAll { it.first is InsertPage }) return
        notifyDataSetChanged()
        val restored = joinedItems.indexOfFirst { it.first === anchor }
        if (restored >= 0 && restored != viewer.pager.currentItem) viewer.pager.setCurrentItem(restored, false)
    }

    fun refresh() {
        if (!splitting && splitPages.isNotEmpty()) cleanupPageSplit()
        readerThemedContext = viewer.activity.createReaderThemeContext()
    }

    // SY -->
    private fun setJoinedItems(useSecondPage: Boolean = false) {
        val oldCurrent = joinedItems.getOrNull(viewer.pager.currentItem)
        val keepSecond = useSecondPage || waitingForRequestedSecond(oldCurrent?.second as? ReaderPage, null)
        if (!viewer.config.doublePages) {
            // If not in double mode, set up items like before
            subItems.forEach { readerItem ->
                if (readerItem is ReaderPage) {
                    readerItem.shiftedPage = false
                }
            }
            this.joinedItems = subItems.map { Pair(it, null) }.toMutableList()
            if (viewer is R2LPagerViewer) {
                joinedItems.reverse()
            }
        } else {
            val pagedItems = mutableListOf<MutableList<ReaderPage?>>()
            val otherItems = mutableListOf<ReaderItem>()
            pagedItems.add(mutableListOf())

            // Step 1: segment the pages and transition pages
            subItems.forEach { readerItem ->
                when (readerItem) {
                    is ReaderPage -> {
                        if (pagedItems.last().isNotEmpty() &&
                            pagedItems.last().last()?.chapter?.chapter?.id != readerItem.chapter.chapter.id
                        ) {
                            pagedItems.add(mutableListOf())
                        }
                        pagedItems.last().add(readerItem)
                    }
                    is ChapterTransition -> {
                        otherItems.add(readerItem)
                        pagedItems.add(mutableListOf())
                    }
                }
            }

            val subJoinedItems = mutableListOf<Pair<ReaderItem, ReaderItem?>>()

            // Step 2: run through each set of pages
            pagedItems.forEach { items ->
                items.forEach { it?.shiftedPage = false }

                // Step 3: If pages have been shifted,
                if (viewer.config.shiftDoublePage) {
                    val index = items.indexOf(pageToShift)
                    // Go from the current page and work your way back to the first page,
                    // or the first page that's a full page.
                    // This is done in case user tries to shift a page after a full page
                    val fullPageBeforeIndex = if (index > -1) {
                        items.take(index).indexOfLast { it?.fullPage == true }
                    } else {
                        -1
                    }.coerceAtLeast(0)

                    // Add a shifted page to the first place there isnt a full page
                    run loop@{
                        (fullPageBeforeIndex until items.size).forEach {
                            if (items[it]?.fullPage == false) {
                                items[it]?.shiftedPage = true
                                return@loop
                            }
                        }
                    }
                }

                // Step 4: Add blanks for chunking
                var itemIndex = 0
                while (itemIndex < items.size) {
                    val currentItem = items[itemIndex]
                    currentItem?.isolatedPage = false
                    if (currentItem?.fullPage == true || currentItem?.shiftedPage == true) {
                        // Add a 'blank' page after each full page. It will be used when chunked to solo a page
                        items.add(itemIndex + 1, null)
                        if (
                            currentItem.fullPage &&
                            itemIndex > 0 &&
                            items[itemIndex - 1] != null &&
                            (itemIndex - 1) % 2 == 0
                        ) {
                            // If a page is a full page, check if the previous page needs to be isolated
                            // we should check if it's an even or odd page, since even pages need shifting
                            // For example if Page 1 is full, Page 0 needs to be isolated
                            // No need to take account shifted pages, because null additions should
                            // always have an odd index in the list
                            items[itemIndex - 1]?.isolatedPage = true
                            items.add(itemIndex, null)
                            itemIndex++
                        }
                        itemIndex++
                    }
                    itemIndex++
                }

                // Step 5: chunk em
                if (items.isNotEmpty()) {
                    subJoinedItems.addAll(items.chunked(2).map { Pair(it.first()!!, it.getOrNull(1)) })
                }

                otherItems.getOrNull(pagedItems.indexOf(items))?.let {
                    subJoinedItems.add(Pair(it, null))
                }
            }

            if (viewer is R2LPagerViewer) {
                subJoinedItems.reverse()
            }

            this.joinedItems = subJoinedItems
        }
        notifyDataSetChanged()

        // Step 6: Move back to our previous page or transition page
        // The listener is likely off around now, but either way when shifting or doubling,
        // we need to set the page back correctly
        // We will however shift to the first page of the new chapter if the last page we were are
        // on is not in the new chapter that has loaded
        val newPage = when {
            oldCurrent?.first is ReaderPage &&
                (oldCurrent.first as ReaderPage).chapter != currentChapter &&
                (oldCurrent.second as? ChapterTransition)?.from != currentChapter ->
                subItems.find { it is ReaderPage && it.chapter == currentChapter }
            keepSecond -> oldCurrent?.second ?: oldCurrent?.first
            else -> oldCurrent?.first ?: return
        }

        // A removed insert has no numeric equivalent after pairing. Locate its
        // physical page in either side of the new spread before reattaching the listener.
        val anchor = if (newPage is InsertPage && !splitting) newPage.parent else newPage
        val index = when {
            newPage is ChapterTransition && joinedItems.none { it.first == newPage || it.second == newPage } -> {
                val filteredPages = joinedItems.filter {
                    it.first is ReaderPage &&
                        (it.first as ReaderPage).chapter == newPage.to
                }
                val page = if (newPage is ChapterTransition.Next) {
                    filteredPages.minByOrNull { (it.first as ReaderPage).index }?.first
                } else {
                    filteredPages.maxByOrNull { (it.first as ReaderPage).index }?.first
                }
                joinedItems.indexOfFirst { it.first == page || it.second == page }
            }
            else -> joinedItems.indexOfFirst { it.first == anchor || it.second == anchor }
        }

        if (index >= 0) viewer.pager.setCurrentItem(index, false)
    }

    fun splitDoublePages() {
        setJoinedItems()
    }
    // SY <--
}
