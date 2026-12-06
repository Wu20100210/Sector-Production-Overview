package main

import arc.Core
import arc.Events
import arc.util.Align
import arc.util.Time
import mindustry.Vars
import mindustry.game.EventType.Trigger
import mindustry.type.Item
import mindustry.type.Sector

/**
 * Warns the player when the sector they are playing has negative resource production.
 *
 * The check runs once every configured interval (one minute by default). The timer is per
 * sector and pauses while the game is paused, so a reminder cannot pile up in menus. If the
 * interval or the feature is changed in the settings, the next check follows the new values.
 */
object SectorProductionReminder{

    /** One popup id, so a new reminder replaces the previous one instead of stacking on it. */
    private const val notificationId = "sectorprod-negative-alert"

    private var installed = false
    private var watchedSector: Sector? = null
    private var elapsed = 0f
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

        //a stable id also makes the game replace any older reminder still on screen
        val position = SectorProductionSettings.negativeAlertPosition()
        val align = when(position){
            1 -> Align.center
            2 -> Align.bottom
            else -> Align.top
        }
        val topPad = if(position == 0) 90 else 0
        val bottomPad = if(position == 2) 90 else 0

        Vars.ui.showInfoPopup(text, notificationId, 6f, align, topPad, 0, bottomPad, 0)
    }
}
