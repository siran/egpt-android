package app.egpt.android.notes

/** One picture of a gallery: where it is (as the node or note names it) and the caption shown under it. */
data class GalleryImage(val target: String, val label: String)

object GalleryLogic {
    fun clamp(index: Int, size: Int) = if (size <= 0) 0 else index.coerceIn(0, size - 1)

    /** "3 / 12" for a 0-based [index]. */
    fun counter(index: Int, size: Int) = "${clamp(index, size) + 1} / $size"

    /** The image items of a timeline, in order; [label] names each one. Items without an address are skipped. */
    fun fromTimeline(items: List<DiaryItem>, label: (DiaryItem) -> String): List<GalleryImage> =
        items.filter(::isGalleryItem).map { GalleryImage(it.url!!, label(it)) }

    /** Position of [item] among the gallery images of [items]; 0 when it is not one of them. */
    fun indexOfItem(items: List<DiaryItem>, item: DiaryItem): Int =
        items.filter(::isGalleryItem).indexOfFirst { it === item }.coerceAtLeast(0)

    fun fromBlocks(blocks: List<Block>): List<GalleryImage> =
        blocks.filterIsInstance<Block.Image>().map { GalleryImage(it.url, it.alt) }

    private fun isGalleryItem(i: DiaryItem) = DiaryLabel.isImage(i) && i.url != null
}
