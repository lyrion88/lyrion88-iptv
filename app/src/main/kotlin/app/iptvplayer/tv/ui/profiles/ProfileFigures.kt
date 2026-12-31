package app.iptvplayer.tv.ui.profiles

import androidx.annotation.DrawableRes
import app.iptvplayer.tv.R

/** Vorgegebene Bilder fuer Profile. Der Name steht in Profile.avatar und auf allen Geraeten, deshalb nie aendern. */
enum class ProfileFigure(val id: String, @DrawableRes val image: Int) {
    Orc("orc", R.drawable.avatar_orc),
    Dragon("dragon", R.drawable.avatar_dragon),
    Wizard("wizard", R.drawable.avatar_wizard),
    Knight("knight", R.drawable.avatar_knight),
    Wolf("wolf", R.drawable.avatar_wolf),
    Unicorn("unicorn", R.drawable.avatar_unicorn),
    Elf("elf", R.drawable.avatar_elf),
    Dwarf("dwarf", R.drawable.avatar_dwarf),
    Vampire("vampire", R.drawable.avatar_vampire),
    Robot("robot", R.drawable.avatar_robot),
    Astronaut("astronaut", R.drawable.avatar_astronaut),
    Pirate("pirate", R.drawable.avatar_pirate),
    Phoenix("phoenix", R.drawable.avatar_phoenix),
    Troll("troll", R.drawable.avatar_troll),
    Goblin("goblin", R.drawable.avatar_goblin),
    Mermaid("mermaid", R.drawable.avatar_mermaid),
    Ninja("ninja", R.drawable.avatar_ninja),
    Viking("viking", R.drawable.avatar_viking),
    Lion("lion", R.drawable.avatar_lion),
    Owl("owl", R.drawable.avatar_owl),
    Fox("fox", R.drawable.avatar_fox),
    Ghost("ghost", R.drawable.avatar_ghost),
    Alien("alien", R.drawable.avatar_alien),
    Cat("cat", R.drawable.avatar_cat),
;

    companion object {
        fun of(id: String?): ProfileFigure? = entries.find { it.id == id }
    }
}
