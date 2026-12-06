package main

import arc.Events
import arc.util.Log
import mindustry.game.EventType.ClientLoadEvent
import mindustry.mod.Mod

/** Adds a single window where all captured sectors and their resource production can be seen. */
class SectorProductionMod : Mod(){

    init{
        Log.info("Loaded Sector Production Overview mod.")

        //client-side only; the overview reads campaign save data and needs the game UI
        Events.on(ClientLoadEvent::class.java){
            SectorProductionZoom.apply()
            SectorProductionZoom.installSpeed()
            SectorProductionSettings.install()
            SectorProductionScreenWake.install()
            SectorProductionUi.install()
            SectorProductionSectorStats.install()
            SectorProductionReminder.install()
            SectorProductionUpdateChecker.autoCheck()
        }
    }
}
