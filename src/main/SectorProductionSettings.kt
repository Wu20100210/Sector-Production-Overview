package main

import arc.Core
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable

/** Client-side preferences of the overview, exposed as a category in the game's settings dialog. */
object SectorProductionSettings{

    /** When true, rates are shown per second instead of per minute. */
    private const val perSecondKey = "sectorprod-units-per-second"
    /** When true, resource values use fixed-width columns so they line up vertically. */
    private const val alignColumnsKey = "sectorprod-align-columns"

    private var installed = false

    fun perSecond(): Boolean = Core.settings.getBool(perSecondKey, false)

    fun alignColumns(): Boolean = Core.settings.getBool(alignColumnsKey, true)

    /** Adds the mod's settings page. The overview reads these values whenever it is rebuilt. */
    fun install(){
        if(installed) return
        installed = true

        Vars.ui.settings.addCategory(
            Core.bundle.get("sectorprod.settingsCategory", "Sector Production Overview"),
            Icon.production
        ) { table: SettingsTable ->
            table.checkPref(perSecondKey, false)
            table.checkPref(alignColumnsKey, true)

            //a plain button row, implemented as a custom setting so it survives settings rebuilds
            table.pref(object : SettingsTable.Setting("sectorprod-resource-order"){
                override fun add(table: SettingsTable){
                    val button = table.button(title, Icon.list, Runnable { SectorProductionResourceOrder.showDialog() })
                        .height(45f).minWidth(240f).left().padTop(7f).get()
                    addDesc(button)
                    table.row()
                }
            })
        }
    }
}
