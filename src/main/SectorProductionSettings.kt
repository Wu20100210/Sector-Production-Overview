package main

import arc.Core
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.ui.dialogs.SettingsMenuDialog.SettingsTable

/** Client-side preferences of the overview, exposed as a category in the game's settings dialog. */
object SectorProductionSettings{

    /** Mirror used when the player has not configured one of their own. */
    const val defaultMirrorUrl = "https://gh.tinylake.top/"

    /** When true, rates are shown per second instead of per minute. */
    private const val perSecondKey = "sectorprod-units-per-second"
    /** When true, resource values use fixed-width columns so they line up vertically. */
    private const val alignColumnsKey = "sectorprod-align-columns"
    /** When true, the game keeps the device screen awake while it is running. */
    private const val keepAwakeKey = "sectorprod-keep-awake"
    /** When true, the mod checks for a newer release on startup. */
    private const val updateCheckKey = "sectorprod-update-check"
    /** When true, update checks and downloads go through a GitHub mirror. */
    private const val updateMirrorKey = "sectorprod-update-mirror"
    /** Mirror site used for update checks, as a URL prefix. Empty means "use the built-in one". */
    private const val updateMirrorUrlKey = "sectorprod-update-mirror-url"
    /** Version that the player chose to skip in the update dialog. */
    private const val skippedUpdateKey = "sectorprod-skipped-update"
    /** When true, the player is reminded when the current sector's production goes negative. */
    private const val negativeAlertKey = "sectorprod-negative-alert"
    /** How often the negative-production reminder appears, in minutes. */
    private const val negativeAlertIntervalKey = "sectorprod-negative-alert-interval"
    /** Where the negative-production reminder appears on screen: 0 top, 1 center, 2 bottom. */
    private const val negativeAlertPositionKey = "sectorprod-negative-alert-position"

    private var installed = false

    fun perSecond(): Boolean = Core.settings.getBool(perSecondKey, false)

    fun alignColumns(): Boolean = Core.settings.getBool(alignColumnsKey, false)

    fun keepAwake(): Boolean = Core.settings.getBool(keepAwakeKey, true)

    fun updateCheck(): Boolean = Core.settings.getBool(updateCheckKey, true)

    fun updateMirror(): Boolean = Core.settings.getBool(updateMirrorKey, true)

    fun updateMirrorUrl(): String = Core.settings.getString(updateMirrorUrlKey, defaultMirrorUrl)

    fun setUpdateMirrorUrl(url: String){
        Core.settings.put(updateMirrorUrlKey, url.trim())
    }

    fun skippedUpdate(): String = Core.settings.getString(skippedUpdateKey, "")

    fun skipUpdate(version: String){
        Core.settings.put(skippedUpdateKey, version)
    }

    fun negativeAlert(): Boolean = Core.settings.getBool(negativeAlertKey, true)

    fun negativeAlertMinutes(): Int = Core.settings.getInt(negativeAlertIntervalKey, 1).coerceIn(1, 60)

    fun negativeAlertPosition(): Int = Core.settings.getInt(negativeAlertPositionKey, 0).coerceIn(0, 2)

    /** Adds the mod's settings page. The overview reads these values whenever it is rebuilt. */
    fun install(){
        if(installed) return
        installed = true

        Vars.ui.settings.addCategory(
            Core.bundle.get("sectorprod.settingsCategory", "Sector Production Overview"),
            Icon.production
        ) { table: SettingsTable ->
            table.checkPref(perSecondKey, false)
            table.checkPref(alignColumnsKey, false)
            table.checkPref(keepAwakeKey, true)

            //negative-production reminder
            table.checkPref(negativeAlertKey, true)
            table.sliderPref(negativeAlertIntervalKey, 1, 1, 10, 1) { minutes ->
                Core.bundle.format("sectorprod.minutes", minutes)
            }
            table.sliderPref(negativeAlertPositionKey, 0, 0, 2, 1) { position ->
                when(position){
                    1 -> Core.bundle.get("sectorprod.position.center", "Center")
                    2 -> Core.bundle.get("sectorprod.position.bottom", "Bottom")
                    else -> Core.bundle.get("sectorprod.position.top", "Top")
                }
            }

            table.checkPref(updateCheckKey, true)
            table.checkPref(updateMirrorKey, true)
            table.textPref(updateMirrorUrlKey, defaultMirrorUrl)

            //custom camera zoom range
            SectorProductionZoom.install(table)

            //plain button rows, implemented as custom settings so they survive settings rebuilds
            table.pref(object : SettingsTable.Setting("sectorprod-display-options"){
                override fun add(table: SettingsTable){
                    val button = table.button(title, Icon.settings, Runnable { SectorProductionDisplay.showDialog() })
                        .height(45f).minWidth(240f).left().padTop(7f).get()
                    addDesc(button)
                    table.row()
                }
            })

            table.pref(object : SettingsTable.Setting("sectorprod-resource-order"){
                override fun add(table: SettingsTable){
                    val button = table.button(title, Icon.list, Runnable { SectorProductionResourceOrder.showDialog() })
                        .height(45f).minWidth(240f).left().padTop(7f).get()
                    addDesc(button)
                    table.row()
                }
            })

            table.pref(object : SettingsTable.Setting("sectorprod-check-updates"){
                override fun add(table: SettingsTable){
                    val button = table.button(title, Icon.refresh, Runnable { SectorProductionUpdateChecker.check(true) })
                        .height(45f).minWidth(240f).left().padTop(7f).get()
                    addDesc(button)
                    table.row()
                }
            })
        }
    }
}
