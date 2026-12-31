package app.iptvplayer.data.catalog

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.iptvplayer.core.Account
import app.iptvplayer.core.ContentKind
import app.iptvplayer.core.TitleFilter
import app.iptvplayer.data.account.HttpClients
import java.io.File
import kotlin.system.measureTimeMillis
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MOVIES = 50_000

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30])
class LargeImportTest {
    @Test fun `50000 Filme importieren`() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val database = CatalogDatabase.create(context)
        FakeProvider().use { provider ->
            provider.fill()
            val plot = "Eine lange Beschreibung. ".repeat(16)
            val body = (1..MOVIES).joinToString(",", "[", "]") {
                """{"num":$it,"name":"Film Nummer $it","stream_id":$it,"category_id":"${it % 100}",""" +
                    """"stream_icon":"http://bilder.example/poster/$it.jpg","rating":"7.1","added":"${1_600_000_000 + it}",""" +
                    """"container_extension":"mkv","plot":"$plot"}"""
            }
            provider.answer("get_vod_streams", body)
            provider.answer(
                "get_vod_categories",
                (0 until 100).joinToString(",", "[", "]") { """{"category_id":"$it","category_name":"K$it"}""" },
            )
            val repository = CatalogRepositoryImpl(
                database, File(context.cacheDir, "catalog"),
                flowOf(Account(provider.url, "u", "p")), HttpClients.create(), System::currentTimeMillis,
            )

            val import = measureTimeMillis { repository.refresh() }
            var all = 0
            val load = measureTimeMillis { all = repository.movies(TitleFilter.All).size }
            val find = measureTimeMillis {
                assertEquals(listOf("49999"), repository.movies(TitleFilter.Search("nummer 49999")).map { it.id })
            }
            val count = measureTimeMillis {
                val categories = repository.categories(ContentKind.Movie).first()
                assertEquals(100, categories.size)
                assertEquals(MOVIES, categories.sumOf { it.second })
            }
            println(
                "$MOVIES Filme, ${body.length / 1_000_000} MB: Import $import ms, alle laden $load ms, " +
                    "Suche $find ms, Kategorien $count ms",
            )

            assertEquals(MOVIES, all)
            assertEquals(500, repository.movies(TitleFilter.InCategory("7")).size)
            val newest = repository.movies(TitleFilter.Newest(3))
            assertEquals(listOf("50000", "49999", "49998"), newest.map { it.id })
            assertEquals("Film Nummer 50000", newest.first().title)
        }
        database.close()
    }
}
