package main

import arc.Core
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable

/**
 * Custom camera zoom range.
 *
 * Mindustry derives the in-game zoom limits from the two float settings
 * `minzoomingamemultiplier` and `maxzoomingamemultiplier`, which it reads every frame, so writing
 * those values changes the zoom range immediately.
 *
 * The mod stores its own percentages and only overrides the vanilla multipliers while a value is
 * configured; when the player resets the settings page, the multipliers that were in use before
 * the mod touched them are restored, so the vanilla graphics options keep working.
 */
object SectorProductionZoom{

    /** How far the camera can zoom out, in percent of the vanilla limit. */
    private const val minKey = "sectorprod-zoom-min"
    /** How far the camera can zoom in, in percent of the vanilla limit. */
    private const val maxKey = "sectorprod-zoom-max"

    private const val vanillaMinKey = "minzoomingamemultiplier"
    private const val vanillaMaxKey = "maxzoomingamemultiplier"

    /** Values the vanilla multipliers had before the mod changed them. */
    private const val originalMinKey = "sectorprod-zoom-orig-min"
    private const val originalMaxKey = "sectorprod-zoom-orig-max"

    private const val defaultPercent = 100

    fun zoomOutPercent(): Int = Core.settings.getInt(minKey, defaultPercent)

    fun zoomInPercent(): Int = Core.settings.getInt(maxKey, defaultPercent)

    fun setZoomOut(percent: Int){
        Core.settings.put(minKey, percent)
        apply()
    }

    fun setZoomIn(percent: Int){
        Core.settings.put(maxKey, percent)
        apply()
    }

    /** Pushes the configured range into the settings the renderer reads every frame. */
    fun apply(){
        if(Core.settings.has(minKey)){
            Core.settings.put(vanillaMinKey, (zoomOutPercent() / 100f).coerceIn(1f, 24f))
        }else if(Core.settings.has(originalMinKey)){
            Core.settings.put(vanillaMinKey, Core.settings.getFloat(originalMinKey, 1f))
        }

        if(Core.settings.has(maxKey)){
            Core.settings.put(vanillaMaxKey, (zoomInPercent() / 100f).coerceIn(1f, 12f))
        }else if(Core.settings.has(originalMaxKey)){
            Core.settings.put(vanillaMaxKey, Core.settings.getFloat(originalMaxKey, 1f))
        }
    }

    /** Remembers the vanilla limits so they can be restored when the mod settings are reset. */
    private fun rememberOriginals(){
        if(!Core.settings.has(originalMinKey)){
            Core.settings.put(originalMinKey, Core.settings.getFloat(vanillaMinKey, 1f))
        }
        if(!Core.settings.has(originalMaxKey)){
            Core.settings.put(originalMaxKey, Core.settings.getFloat(vanillaMaxKey, 1f))
        }
    }

    /** @return a label like "2x" or "1.5x". */
    private fun label(percent: Int): String{
        val multiplier = percent / 100f
        return if(multiplier == multiplier.toInt().toFloat()) "${multiplier.toInt()}x" else "${multiplier}x"
    }

    /** Adds the zoom sliders to the mod's settings page. Called once per settings rebuild. */
    fun install(table: SettingsTable){
        rememberOriginals()

        table.sliderPref(minKey, defaultPercent, 100, 2400, 25, { percent -> label(percent) }, { percent ->
            setZoomOut(percent)
        })

        table.sliderPref(maxKey, defaultPercent, 100, 1200, 25, { percent -> label(percent) }, { percent ->
            setZoomIn(percent)
        })

        apply()
    }
}
