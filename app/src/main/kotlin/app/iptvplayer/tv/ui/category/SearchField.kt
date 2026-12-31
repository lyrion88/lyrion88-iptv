package app.iptvplayer.tv.ui.category

import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import app.iptvplayer.tv.ui.common.EntryField

@Composable
fun SearchField(query: String, onQueryChange: (String) -> Unit, hint: String, modifier: Modifier = Modifier) {
    EntryField(query, onQueryChange, hint, modifier.width(300.dp), imeAction = ImeAction.Search)
}
