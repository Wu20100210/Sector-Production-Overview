package main

import arc.Core
import arc.Events
import arc.scene.actions.Actions
import arc.scene.event.Touchable
import arc.scene.ui.layout.Scl
import arc.scene.ui.layout.Table
import arc.util.Time
import mindustry.Vars
import mindustry.game.EventType.Trigger
import mindustry.type.Item
import mindustry.type.Sector
import mindustry.ui.Styles

/**
 * Warns the player when the sector they are playing has negative resource production.
 *
 * The check runs once every configured interval (one minute by default). The timer is per
 * sector and pauses while the game is paused, so a reminder cannot pile up in menus. If the
 * interval or the feature is changed in the settings, the next check follows the new values.
 */
object SectorProductionReminder{

    /** Stable scene name, so every new reminder replaces any older one instead of stacking. */
    private const val notificationName = "sectorprod-negative-alert"

    private var installed = false
    private var watchedSector: Sector? = null
    private var elapsed = 0f
    /** The reminder currently on screen, so a new one can replace it. */
    private var popup: Table? = null
    /** Guards against duplicate calls from repeated update listeners in the same moment. */
    private var hasNotified = false
    private var lastNotifyAt = 0L

    fun install(){
        if(installed) return
        installed = true

        Events.run(Trigger.update, Runnable { update() })
    }

    private fun update(){
        if(!SectorProductionSettings.negativeAlert()){
            reset()
            return
        }

        if(!Vars.state.isGame() || Vars.state.isMenu()){
            reset()
            return
        }

        val sector = Vars.state.getSector()
        if(sector == null || !sector.isBeingPlayed() || !sector.hasBase()){
            reset()
            return
        }

        //start the countdown from the moment the player enters this sector
        if(sector !== watchedSector){
            watchedSector = sector
            elapsed = 0f
            return
        }

        //do not count time spent paused (including the planet map)
        if(Vars.state.isPaused()) return

        elapsed += Time.delta

        val interval = SectorProductionSettings.negativeAlertMinutes() * 60f
        if(elapsed >= interval){
            elapsed = 0f
            val negative = SectorProductionStats.negativeProduction(sector)
            if(negative.isNotEmpty()) notify(sector, negative)
        }
    }

    private fun reset(){
        watchedSector = null
        elapsed = 0f
    }

    private fun notify(sector: Sector, negative: ArrayList<Pair<Item, Float>>){
        //never show two copies of the same reminder at once
        val now = Time.nanos()
        if(hasNotified && now - lastNotifyAt < 1000000000L) return
        hasNotified = true
        lastNotifyAt = now

        val perSecond = SectorProductionSettings.perSecond()
        val shown = negative.take(4).joinToString("  ") { (item, mean) ->
            "[red]" + item.localizedName + "[] " + SectorProductionStats.formatRate(mean, perSecond)
        }
        val suffix = if(negative.size > 4) "  ..." else ""
        val text = Core.bundle.format(
            "sectorprod.negativeAlert.message",
            "[accent]" + sector.name(),
            shown + suffix
        )

        //remove the previous reminder (including one left by a duplicate listener), then place the new one
        popup?.remove()
        popup = null
        Core.scene.find(notificationName)?.remove()

        val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
        val screenHeight = Core.graphics.getHeight() / Scl.scl(1f)

        val overlay = Table()
        overlay.name = notificationName
        overlay.setFillParent(true)
        overlay.touchable = Touchable.disabled
        overlay.update {
            if(Vars.state.isMenu()){
                overlay.remove()
                if(popup === overlay) popup = null
            }
        }

        val panel = Table(Styles.black3)
        panel.margin(6f)
        panel.touchable = Touchable.disabled
        panel.add(text).style(Styles.outlineLabel).wrap().maxWidth((screenWidth - 32f).coerceAtLeast(160f))
        panel.pack()

        val xPercent = SectorProductionSettings.negativeAlertX()
        val yPercent = SectorProductionSettings.negativeAlertY()
        val left = (screenWidth * xPercent / 100f - panel.width / 2f)
            .coerceIn(8f, (screenWidth - panel.width - 8f).coerceAtLeast(8f))
        val top = (screenHeight * yPercent / 100f - panel.height / 2f)
            .coerceIn(8f, (screenHeight - panel.height - 8f).coerceAtLeast(8f))

        //the cell places the panel at the configured top-left position; the overlay itself fills the screen
        overlay.add(panel).left().top().padLeft(left).padTop(top)
        overlay.actions(Actions.delay(6f), Actions.remove())
        Core.scene.add(overlay)
        popup = overlay
    }
}
