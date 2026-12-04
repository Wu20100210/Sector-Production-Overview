package main

import arc.func.Boolp
import arc.scene.event.Touchable
import arc.scene.ui.layout.Table
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.ui.Styles
import mindustry.ui.dialogs.PlanetDialog

/**
 * Puts the overview button on top of the planet map screen and keeps it there across
 * re-opens and window resizes (the vanilla dialog rebuilds all of its children on show).
 */
object SectorProductionUi{

    private var overview: SectorProductionOverview? = null
    private var button: Table? = null
    private var installed = false

    fun install(){
        if(installed) return
        installed = true

        overview = SectorProductionOverview()

        //shown() listeners run after the dialog's own setup(), which clears all its children.
        Vars.ui.planet.shown { attach() }
    }

    private fun attach(){
        val planet = Vars.ui.planet
        val existing = button

        if(existing != null && existing.parent === planet) return

        val overlay = existing ?: createButton().also { button = it }
        planet.addChild(overlay)
    }

    private fun createButton(): Table{
        val overlay = Table()
        overlay.setFillParent(true)
        overlay.touchable = Touchable.childrenOnly
        overlay.top()
        //only relevant in the normal planet view, not while the map is used for selecting/launching
        overlay.visible(Boolp { Vars.ui.planet.mode == PlanetDialog.Mode.look })

        val panel = Table()
        panel.background(Styles.black6)
        panel.margin(6f)
        panel.button("@sectorprod.open", Icon.production, Runnable { overview?.show() })
            .height(48f).minWidth(190f).pad(3f).tooltip("@sectorprod.tooltip")
        panel.button(Icon.play, Styles.squarei, Runnable { SectorProductionMusicUi.showDialog() })
            .size(48f).pad(3f).tooltip("@sectorprod.music.tooltip")

        overlay.add(panel).padTop(10f)
        return overlay
    }
}
