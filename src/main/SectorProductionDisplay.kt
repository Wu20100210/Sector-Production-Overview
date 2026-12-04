package main

import arc.Core
import arc.graphics.Color
import arc.scene.ui.ScrollPane
import arc.scene.ui.layout.Scl
import arc.scene.ui.layout.Table
import mindustry.gen.Icon
import mindustry.ui.dialogs.BaseDialog

/**
 * Custom display options of the overview window.
 *
 * Every option is a plain boolean preference, so the overview simply reads them while rebuilding
 * and changes take effect the next time the window is opened.
 */
object SectorProductionDisplay{

    /** A part of the overview that can be turned on or off. */
    enum class Option(val key: String, val labelKey: String, val fallback: String, val def: Boolean){
        searchBar("search-bar", "sectorprod.display.searchBar", "Search bar", true),
        header("header", "sectorprod.display.header", "Planet title and sector count", true),
        sortBar("sort-bar", "sectorprod.display.sortBar", "Sort bar", true),
        totals("totals", "sectorprod.display.totals", "Planet totals", true),
        production("production", "sectorprod.display.production", "Output lines", true),
        launch("launch", "sectorprod.display.launch", "Launch lines", true),
        receive("receive", "sectorprod.display.receive", "Receive lines", true),
        links("links", "sectorprod.display.links", "Launch destinations and receive sources", true),
        attacked("attacked", "sectorprod.display.attacked", "Under attack warning", true),
        hideIdle("hide-idle", "sectorprod.display.hideIdle", "Hide sectors without recorded output", false),
        note("note", "sectorprod.display.note", "Footer note", true);

        fun label(): String = Core.bundle.get(labelKey, fallback)
    }

    private fun prefKey(option: Option): String = "sectorprod-show-" + option.key

    fun show(option: Option): Boolean = Core.settings.getBool(prefKey(option), option.def)

    fun set(option: Option, value: Boolean){
        Core.settings.put(prefKey(option), value)
    }

    /** Restores the default visibility of every option. */
    fun reset(){
        for(option in Option.values()) Core.settings.remove(prefKey(option))
    }

    fun enableAll(){
        for(option in Option.values()) set(option, true)
    }

    fun showDialog(){
        OptionsDialog().show()
    }

    private class OptionsDialog : BaseDialog(Core.bundle.get("sectorprod.display.title", "Display options")){

        private val list = Table()
        private val pane: ScrollPane

        init{
            cont.top()

            val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
            val screenHeight = Core.graphics.getHeight() / Scl.scl(1f)
            val width = (screenWidth - 60f).coerceIn(300f, 460f)
            val height = (screenHeight * 0.55f).coerceIn(220f, 600f)

            cont.add("[lightgray]" + Core.bundle.get("sectorprod.display.info",
                "Choose what the overview window shows. Changes apply the next time the window is opened."))
                .width(width).wrap().left().pad(8f).fontScale(0.9f).row()

            pane = cont.pane(list).width(width).height(height).top().get()
            pane.setScrollingDisabled(true, false)

            refresh()

            buttons.button(Core.bundle.get("sectorprod.display.enableAll", "Enable all"), Icon.ok, Runnable {
                SectorProductionDisplay.enableAll()
                refresh()
            }).size(190f, 64f)

            buttons.button(Core.bundle.get("sectorprod.display.reset", "Reset to defaults"), Icon.undo, Runnable {
                SectorProductionDisplay.reset()
                refresh()
            }).size(190f, 64f)

            addCloseButton()
        }

        private fun refresh(){
            list.clearChildren()
            list.top().left()

            for(option in Option.values()){
                list.check(option.label(), SectorProductionDisplay.show(option)) { value ->
                    SectorProductionDisplay.set(option, value)
                }.left().growX().height(44f).pad(2f).row()
            }
        }
    }
}
