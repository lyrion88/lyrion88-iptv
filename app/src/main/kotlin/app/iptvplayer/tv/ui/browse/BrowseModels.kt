package app.iptvplayer.tv.ui.browse

/** [image] und [backdrop] nehmen alles, was Coil laden kann: Drawable-ID oder URL. */
data class BrowseItem(
    val id: String,
    val title: String,
    val meta: String = "",
    val description: String = "",
    val image: Any? = null,
    val backdrop: Any? = null,
    val badge: String? = null,
    val progress: Float? = null,
)

enum class CardShape { Landscape, Poster }

data class BrowseRow(
    val id: String,
    val title: String,
    val shape: CardShape,
    val items: List<BrowseItem>,
)
