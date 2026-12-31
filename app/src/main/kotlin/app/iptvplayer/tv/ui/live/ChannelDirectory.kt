package app.iptvplayer.tv.ui.live

import app.iptvplayer.core.Category
import app.iptvplayer.core.Channel
import app.iptvplayer.core.searchKey

/** Senderliste mit fertigen Nachschlagetabellen. Bei tausenden Sendern nicht auf dem Haupt-Thread erzeugen. */
class ChannelDirectory(val categories: List<Category>, val channels: List<Channel>) {
    val byId: Map<String, Channel> = channels.associateBy { it.id }
    private val byCategory = channels.groupBy { it.categoryId }
    private val keys = channels.map { searchKey(it.name) }

    fun inCategory(id: String): List<Channel> = byCategory[id].orEmpty()

    /** Gleiche Regeln wie [app.iptvplayer.core.search], aber mit vorbereiteten Schluesseln. */
    fun search(query: String): List<Channel> {
        val words = searchKey(query).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return channels
        return channels.filterIndexed { i, _ -> words.all { it in keys[i] } }
    }
}
