package main

import arc.Core
import arc.Events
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

    private var installed = false
    private var watchedSector: Sector? = null
    private var elapsed = 0f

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

        Vars.ui.showInfoToast(text, 6f)
    }
}
