package main

import arc.Core
import arc.Events
import arc.graphics.Color
import arc.input.KeyCode
import arc.scene.Element
import arc.scene.Group
import arc.scene.event.InputEvent
import arc.scene.event.InputListener
import arc.scene.ui.TextButton
import arc.scene.ui.layout.Table
import arc.util.Scaling
import arc.util.Time
import mindustry.Vars
import mindustry.core.UI
import mindustry.game.EventType.Trigger
import mindustry.gen.Icon
import mindustry.type.Sector
import mindustry.ui.dialogs.BaseDialog
import kotlin.math.abs

/**
 * The mod's replacement for the vanilla sector stats page.
 *
 * Vanilla's [mindustry.ui.dialogs.PlanetDialog.showStats] lists production, exports and imports
 * with a single fixed layout. This page keeps the non-resource information (play time, waves,
 * threat, unlocked resources and stored items) but renders all rates through
 * [SectorProductionStats], so it follows the mod's unit, alignment and resource-order settings
 * and marks negative production in red.
 *
 * The vanilla stats button is found through the public sector panel and its click is intercepted.
 * Overriding showStats directly would not work, because its package-private visibility cannot be
 * overridden across the mod's separate class loader.
 */
object SectorProductionSectorStats{

    private var installed = false
    /** Marks the stats button of the current panel, so the capture listener is added only once. */
    private val marker = Any()

    /** Watches the planet panel for the vanilla stats button. Call once on client load. */
    fun install(){
        if(installed) return
        installed = true

        Events.run(Trigger.update, Runnable { watchStatsButton() })
    }

    /** Opens the mod page for [sector]. */
    fun show(sector: Sector){
        val dialog = BaseDialog(sector.name())
        dialog.cont.top()

        dialog.cont.pane { c ->
            c.defaults().padBottom(5f)

            val preset = sector.preset
            if(preset != null && preset.description != null){
                c.add(preset.displayDescription()).width(420f).wrap().left().row()
            }

            val save = sector.save
            if(save != null){
                c.add(Core.bundle.get("sectors.time") + " [accent]" + save.getPlayTime()).left().row()
            }

            if(sector.info.attempts > 0){
                c.add(Core.bundle.get("sectors.attempts") + " [accent]" + sector.info.attempts).left().row()
            }

            if(sector.info.waves && sector.hasBase()){
                c.add(Core.bundle.get("sectors.wave") + " [accent]" + sector.info.wave).left().row()
            }

            if(sector.isAttacked() || !sector.hasBase()){
                c.add(Core.bundle.get("sectors.threat") + " [accent]" + sector.displayThreat()).left().row()
            }

            if(save != null && sector.info.resources.size > 0){
                c.add("@sectors.resources").left().row()
                c.table { t ->
                    for(uc in sector.info.resources){
                        if(uc == null) continue
                        t.image(uc.uiIcon).scaling(Scaling.fit).padRight(3f).size(32f)
                    }
                }.padLeft(10f).left().row()
            }

            val lockdown = sector.isAttacked() && !sector.isBeingPlayed()
            if(lockdown){
                c.add(UI.formatIcons(Core.bundle.get("sector.lockdown"))).wrap().fillX().padBottom(10f).row()
            }

            addRates(c, sector)

            val items = sector.items()
            if(sector.hasBase() && items.total > 0){
                c.add("@sectors.stored").left().padTop(4f).row()
                c.table { t ->
                    t.left()
                    t.table { res ->
                        var i = 0
                        for(stack in items){
                            res.image(stack.item.uiIcon).padRight(3f)
                            res.add(UI.formatAmount(Math.max(stack.amount, 0).toLong())).color(Color.lightGray)
                            if(++i % 4 == 0) res.row()
                        }
                    }.padLeft(10f)
                }.left().row()
            }
        }.grow()

        dialog.addCloseButton()

        if(sector.hasBase()){
            dialog.buttons.button("@sector.abandon", Icon.cancel, Runnable {
                confirmAbandon(sector, dialog)
            })
        }

        dialog.show()
    }

    /** Adds the mod's production, launch and receive lines to the page. */
    private fun addRates(table: Table, sector: Sector){
        val items = Vars.content.items()
        val production = FloatArray(items.size)
        val export = FloatArray(items.size)
        val receive = FloatArray(items.size)

        SectorProductionStats.collect(sector.info.production, items, production)
        SectorProductionStats.collect(sector.info.export, items, export)
        SectorProductionStats.collect(sector.info.imports, items, receive)

        val options = SectorProductionStats.options()
        val threshold = SectorProductionStats.showThreshold
        val planet = sector.planet

        //production is always shown, since "no production recorded" is useful information
        SectorProductionStats.addSectorLine(
            table,
            Core.bundle.get("sectorprod.production", "Output"),
            production,
            options,
            null,
            10f,
            4f
        )

        if(export.any { abs(it) >= threshold }){
            SectorProductionStats.addSectorLine(
                table,
                Core.bundle.get("sectorprod.launch", "Launch"),
                export,
                options,
                SectorProductionStats.destinationText(sector),
                10f
            )
        }

        if(receive.any { abs(it) >= threshold }){
            SectorProductionStats.addSectorLine(
                table,
                Core.bundle.get("sectorprod.receive", "Receive"),
                receive,
                options,
                SectorProductionStats.sourcesText(sector, planet),
                10f
            )
        }

        table.add("[lightgray]" + SectorProductionStats.noteText(options.perSecond))
            .padLeft(10f).padTop(2f).fontScale(0.85f).row()
    }

    /** Replaces the vanilla stats page's abandon action, which is implemented as a private method. */
    private fun confirmAbandon(sector: Sector, dialog: BaseDialog){
        Vars.ui.showConfirm("@sector.abandon.confirm", Runnable {
            dialog.hide()

            val planetDialog = Vars.ui.planet
            if(sector.isBeingPlayed()){
                planetDialog.hide()
                //give the hide animation a moment, then remove the sector like vanilla does
                Time.runTask(7f, Runnable {
                    for(core in Vars.player.team().cores().copy()){
                        core.kill()
                    }
                })
            }else{
                sector.info.items.clear()
                sector.info.hasCore = false
                sector.info.production.clear()
                sector.saveInfo()
            }

            planetDialog.selectSector(null)
            refreshSectorList()
        })
    }

    /** Vanilla refreshes its sector list after abandoning; that method is private, so use reflection once. */
    private fun refreshSectorList(){
        try{
            val dialog = Vars.ui.planet
            val method = dialog.javaClass.getDeclaredMethod("rebuildList")
            method.isAccessible = true
            method.invoke(dialog)
        }catch(_: Throwable){
            //the list is rebuilt the next time the planet dialog opens
        }
    }

    /** Finds the vanilla stats button in the public sector panel and intercepts its click. */
    private fun watchStatsButton(){
        val planet = Vars.ui.planet
        if(!planet.isShown()) return

        val button = findStatsButton(planet.sectorTop) ?: return
        if(button.userObject === marker) return

        button.userObject = marker
        button.addCaptureListener(object : InputListener(){
            override fun touchDown(event: InputEvent, x: Float, y: Float, pointer: Int, buttonCode: KeyCode): Boolean{
                val sector = Vars.ui.planet.selected
                if(sector == null || !sector.hasBase()) return false

                //stop the vanilla button before it opens the original stats dialog
                event.stop()
                Core.app.post { show(sector) }
                return true
            }
        })
    }

    private fun findStatsButton(element: Element): TextButton?{
        if(element is TextButton){
            val text = element.text.toString()
            if(text == Core.bundle.get("stats") || text == "@stats" || text == "Stats" || text == "统计"){
                return element
            }
        }

        if(element is Group){
            for(child in element.children){
                val found = findStatsButton(child)
                if(found != null) return found
            }
        }

        return null
    }
}
