package app.pixelboard

import android.content.res.Resources
import android.graphics.BitmapFactory

/** The built-in animations. The pictures hold all frames below each other. Favorites are saved by name. */
enum class Animation(val group: Group, val title: Int, private val picture: Int, val frameMs: Int) {
    COCOA(Group.COZY, R.string.anim_cocoa, R.drawable.anim_kakao, 140),
    FIRE(Group.COZY, R.string.anim_fire, R.drawable.anim_kaminfeuer, 110),
    CAT(Group.COZY, R.string.anim_cat, R.drawable.anim_schlafende_katze, 180),
    CABIN(Group.COZY, R.string.anim_cabin, R.drawable.anim_verschneite_huette, 170),
    TREE(Group.COZY, R.string.anim_tree, R.drawable.anim_weihnachtsbaum, 150),
    RAIN(Group.COZY, R.string.anim_rain, R.drawable.anim_regenfenster, 130),
    FROG(Group.RAINFOREST, R.string.anim_frog, R.drawable.anim_laubfrosch, 160),
    WATERFALL(Group.RAINFOREST, R.string.anim_waterfall, R.drawable.anim_wasserfall, 100),
    SLOTH(Group.RAINFOREST, R.string.anim_sloth, R.drawable.anim_faultier, 190),
    TOUCAN(Group.RAINFOREST, R.string.anim_toucan, R.drawable.anim_tukan, 170),
    CHAMELEON(Group.RAINFOREST, R.string.anim_chameleon, R.drawable.anim_chamaeleon, 140),
    MONSTERA(Group.RAINFOREST, R.string.anim_monstera, R.drawable.anim_regen_auf_monstera, 120),
    TURTLE(Group.RAINFOREST, R.string.anim_turtle, R.drawable.anim_schildkroete, 160),
    FIREFLIES(Group.RAINFOREST, R.string.anim_fireflies, R.drawable.anim_gluehwuermchen, 160),
    SPROUT(Group.RAINFOREST, R.string.anim_sprout, R.drawable.anim_keimling, 190),
    SNAKE(Group.RAINFOREST, R.string.anim_snake, R.drawable.anim_schlange, 130),
    PARROT(Group.RAINFOREST, R.string.anim_parrot, R.drawable.anim_papagei, 150),
    CATERPILLAR(Group.RAINFOREST, R.string.anim_caterpillar, R.drawable.anim_raupe, 140),
    LILY(Group.RAINFOREST, R.string.anim_lily, R.drawable.anim_seerose, 170),
    MORPHO(Group.RAINFOREST, R.string.anim_morpho, R.drawable.anim_blauer_morphofalter, 120),
    TREEHOUSE(Group.RAINFOREST, R.string.anim_treehouse, R.drawable.anim_baumhaus, 160),
    CAMPFIRE(Group.COZY, R.string.anim_campfire, R.drawable.anim_lagerfeuer, 110),
    AQUARIUM(Group.COZY, R.string.anim_aquarium, R.drawable.anim_aquarium, 150),
    SUNSET(Group.COZY, R.string.anim_sunset, R.drawable.anim_sonnenuntergang, 170),
    RECORD(Group.COZY, R.string.anim_record, R.drawable.anim_plattenspieler, 130),
    MUSHROOM(Group.COZY, R.string.anim_mushroom, R.drawable.anim_pilzhaus, 160),
    RAKETE(Group.SPACE, R.string.anim_rakete, R.drawable.anim_rakete, 110),
    SATURN(Group.SPACE, R.string.anim_saturn, R.drawable.anim_saturn, 150),
    ASTRONAUT(Group.SPACE, R.string.anim_astronaut, R.drawable.anim_astronaut, 150),
    UFO(Group.SPACE, R.string.anim_ufo, R.drawable.anim_ufo, 140),
    POLARLICHT(Group.SPACE, R.string.anim_polarlicht, R.drawable.anim_polarlicht, 160),
    ERDE(Group.SPACE, R.string.anim_erde, R.drawable.anim_erde, 170),
    QUALLE(Group.SEA, R.string.anim_qualle, R.drawable.anim_qualle, 150),
    WAL(Group.SEA, R.string.anim_wal, R.drawable.anim_wal, 150),
    KRAKE(Group.SEA, R.string.anim_krake, R.drawable.anim_krake, 150),
    SEEPFERDCHEN(Group.SEA, R.string.anim_seepferdchen, R.drawable.anim_seepferdchen, 160),
    KRABBE(Group.SEA, R.string.anim_krabbe, R.drawable.anim_krabbe, 150),
    U_BOOT(Group.SEA, R.string.anim_u_boot, R.drawable.anim_u_boot, 140),
    RAMEN(Group.TREATS, R.string.anim_ramen, R.drawable.anim_ramen, 150),
    DONUT(Group.TREATS, R.string.anim_donut, R.drawable.anim_donut, 140),
    PFANNKUCHEN(Group.TREATS, R.string.anim_pfannkuchen, R.drawable.anim_pfannkuchen, 160),
    EIS(Group.TREATS, R.string.anim_eis, R.drawable.anim_eis, 150),
    BUBBLE_TEA(Group.TREATS, R.string.anim_bubble_tea, R.drawable.anim_bubble_tea, 160),
    TOASTER(Group.TREATS, R.string.anim_toaster, R.drawable.anim_toaster, 140),
    BLECHROBOTER(Group.RETRO, R.string.anim_blechroboter, R.drawable.anim_blechroboter, 130),
    HUEPFSPIEL(Group.RETRO, R.string.anim_huepfspiel, R.drawable.anim_huepfspiel, 110),
    SCHLANGENSPIEL(Group.RETRO, R.string.anim_schlangenspiel, R.drawable.anim_schlangenspiel, 130),
    TENNIS(Group.RETRO, R.string.anim_tennis, R.drawable.anim_tennis, 90),
    KASSETTE(Group.RETRO, R.string.anim_kassette, R.drawable.anim_kassette, 120),
    LAVALAMPE(Group.RETRO, R.string.anim_lavalampe, R.drawable.anim_lavalampe, 160),
    DRACHE(Group.MAGIC, R.string.anim_drache, R.drawable.anim_drache, 140),
    GEIST(Group.MAGIC, R.string.anim_geist, R.drawable.anim_geist, 160),
    ZAUBERTRANK(Group.MAGIC, R.string.anim_zaubertrank, R.drawable.anim_zaubertrank, 140),
    KRISTALLKUGEL(Group.MAGIC, R.string.anim_kristallkugel, R.drawable.anim_kristallkugel, 150),
    SCHATZTRUHE(Group.MAGIC, R.string.anim_schatztruhe, R.drawable.anim_schatztruhe, 150),
    EINHORN(Group.MAGIC, R.string.anim_einhorn, R.drawable.anim_einhorn, 150);

    enum class Group(val title: Int) {
        RAINFOREST(R.string.group_rainforest),
        COZY(R.string.group_cozy),
        SPACE(R.string.group_space),
        SEA(R.string.group_sea),
        TREATS(R.string.group_treats),
        RETRO(R.string.group_retro),
        MAGIC(R.string.group_magic),
    }

    fun frames(resources: Resources): List<IntArray> =
        framesOf(BitmapFactory.decodeResource(resources, picture, BitmapFactory.Options().apply { inScaled = false }))

    fun toMotif(resources: Resources) = Motif(name, resources.getString(title), frameMs) { frames(resources) }
}
