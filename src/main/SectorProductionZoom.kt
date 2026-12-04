package main

import arc.Core
import arc.Events
import mindustry.Vars
import mindustry.game.EventType.Trigger
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable

/**
 * Custom camera zoom range and zoom speed.
 *
 * Mindustry derives the in-game zoom limits from the two float settings
 * `minzoomingamemultiplier` and `maxzoomingamemultiplier`, which it reads every frame, so writing
 * those values changes the zoom range immediately.
 *
 * Zoom speed is applied by looking at how much the renderer's target scale changed during the
 * current frame (the vanilla input handler calls [mindustry.core.Renderer.scaleCamera] for that)
 * and scaling that step up or down. The listener runs on [Trigger.draw]: Mindustry registers the
 * logic module before the input module, so `Trigger.update` fires before the zoom input is read,
 * while draw always happens after both the input and the renderer have run.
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
    /** Zoom step size, in percent of the vanilla step. */
    private const val speedKey = "sectorprod-zoom-speed"

    private const val vanillaMinKey = "minzoomingamemultiplier"
    private const val vanillaMaxKey = "maxzoomingamemultiplier"

    /** Values the vanilla multipliers had before the mod changed them. */
    private const val originalMinKey = "sectorprod-zoom-orig-min"
    private const val originalMaxKey = "sectorprod-zoom-orig-max"

    private const val defaultPercent = 100

    /** Target scale seen on the previous frame, used to measure the zoom step. */
    private var lastScale = Float.NaN
    private var installed = false

    fun zoomOutPercent(): Int = Core.settings.getInt(minKey, defaultPercent)

    fun zoomInPercent(): Int = Core.settings.getInt(maxKey, defaultPercent)

    fun zoomSpeedPercent(): Int = Core.settings.getInt(speedKey, defaultPercent)

    fun setZoomOut(percent: Int){
        Core.settings.put(minKey, percent)
        apply()
    }

    fun setZoomIn(percent: Int){
        Core.settings.put(maxKey, percent)
        apply()
    }

    fun setZoomSpeed(percent: Int){
        Core.settings.put(speedKey, percent)
        lastScale = Float.NaN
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

    /** Registers the per-frame zoom-speed adjustment. Safe to call more than once. */
    fun installSpeed(){
        if(installed) return
        installed = true

        Events.run(Trigger.draw, Runnable { applySpeed() })
    }

    /**
     * Rescales the zoom step of the current frame.
     *
     * The renderer's target scale only changes between frames when the player zooms (or the mod
     * changes it), so comparing it with the value from the previous frame gives the step the
     * vanilla handler produced.
     */
    private fun applySpeed(){
        val renderer = Vars.renderer ?: return
        val scale = renderer.getScale()

        if(lastScale.isNaN() || lastScale <= 0f || !Core.settings.has(speedKey)){
            lastScale = scale
            return
        }

        if(scale == lastScale){
            lastScale = scale
            return
        }

        val factor = (zoomSpeedPercent() / 100f).coerceIn(1f, 6f)

        if(factor != 1f){
            //scale the multiplicative step, e.g. a 1.1x step becomes 1.3x at 3x speed
            val ratio = scale / lastScale
            renderer.setScale(lastScale * (1f + (ratio - 1f) * factor))
        }

        lastScale = renderer.getScale()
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

        table.sliderPref(speedKey, defaultPercent, 100, 600, 25, { percent -> label(percent) }, { percent ->
            setZoomSpeed(percent)
        })

        apply()
    }
}
