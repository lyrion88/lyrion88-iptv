package app.iptvplayer.tv.ui.profiles

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.tv.material3.Text
import app.iptvplayer.core.Profile

// Alle so dunkel, dass ein weißer Buchstabe darauf gut lesbar bleibt.
private val ProfileColors = listOf(
    Color(0xFF1F62D6), // Blau
    Color(0xFFC92F3D), // Rot
    Color(0xFF1C8548), // Grün
    Color(0xFFB85A00), // Orange
    Color(0xFF7442C8), // Violett
    Color(0xFF0C7C8A), // Türkis
    Color(0xFFB3248C), // Magenta
    Color(0xFF596279), // Schiefergrau
)

/** Hintergrundfarbe zu [Profile.color], 8 gut unterscheidbare. */
fun profileColor(color: Int): Color = ProfileColors[Math.floorMod(color, ProfileColors.size)]

internal val AvatarShape = RoundedCornerShape(percent = 12)

/** Eigene Bilder nach Profil-ID, der Einbau füllt sie. */
val LocalProfileImages = compositionLocalOf<Map<String, ImageBitmap>> { emptyMap() }

/**
 * Abgerundetes Quadrat mit eigenem Bild, Figur oder erstem Buchstaben. Der Buchstabe auch, solange das Bild fehlt
 * (noch nicht abgeglichen, Figur aus einer neueren Fassung). Nicht fokussierbar.
 */
@Composable
fun ProfileAvatar(profile: Profile, size: Dp, modifier: Modifier = Modifier) {
    val picture = modifier.size(size).clip(AvatarShape)
    if (profile.avatar == Profile.OWN_IMAGE) {
        LocalProfileImages.current[profile.id]?.let {
            Image(it, contentDescription = null, modifier = picture, contentScale = ContentScale.Crop)
            return
        }
    }
    ProfileFigure.of(profile.avatar)?.let {
        val image = painterResource(it.image)
        Image(image, contentDescription = null, modifier = picture, contentScale = ContentScale.Crop)
        return
    }
    val fontSize = with(LocalDensity.current) { (size * 0.46f).toSp() }
    Box(
        modifier.size(size).background(profileColor(profile.color), AvatarShape),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            initial(profile.name),
            color = Color.White,
            fontSize = fontSize,
            lineHeight = fontSize * 1.2f,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
        )
    }
}
