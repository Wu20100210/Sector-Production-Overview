package main

import arc.Core
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable

/**
 * Custom camera zoom range.
 *
 * Mindustry derives the in-game zoom limits from the two float settings
 * `minzoomingamemultiplier` and `maxzoomingamemultiplier`, which it reads every frame. Writing
 * those values from the mod's own sliders therefore changes the zoom range immediately, and the
 * values are re-applied on startup so they survive a restart.
 */
object SectorProductionZoom{

    /** How far the camera can zoom out, in percent of the vanilla limit. */
    private const val minKey = "sectorprod-zoom-min"
    /** How far the camera can zoom in, in percent of the vanilla limit. */
    private const val maxKey = "sectorprod-zoom-max"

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

    fun reset(){
        Core.settings.remove(minKey)
        Core.settings.remove(maxKey)
        apply()
    }

    /** Pushes the configured range into the settings the renderer reads. */
    fun apply(){
        val min = (zoomOutPercent() / 100f).coerceIn(1f, 6f)
        val max = (zoomInPercent() / 100f).coerceIn(1f, 6f)

        Core.settings.put("minzoomingamemultiplier", min)
        Core.settings.put("maxzoomingamemultiplier", max)

        //the renderer re-clamps the camera to the new limits on its next update
    }

    /** @return a label like "2.0x". */
    private fun label(percent: Int): String{
        val multiplier = percent / 100f
        return if(multiplier == multiplier.toInt().toFloat()) "${multiplier.toInt()}x" else String.format("%.1fx", multiplier)
    }

    /** Adds the zoom sliders to the mod's settings page. */
    fun install(table: SettingsTable){
        table.sliderPref(minKey, defaultPercent, 100, 600, 25, { percent -> label(percent) }, { percent ->
            setZoomOut(percent)
        })

        table.sliderPref(maxKey, defaultPercent, 100, 400, 25, { percent -> label(percent) }, { percent ->
            setZoomIn(percent)
        })
    }
}
