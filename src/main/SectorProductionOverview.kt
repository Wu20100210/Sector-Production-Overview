package main

import arc.Core
import arc.scene.event.ChangeListener
import arc.scene.event.ClickListener
import arc.scene.event.InputEvent
import arc.scene.event.Touchable
import arc.scene.style.TextureRegionDrawable
import arc.scene.ui.ImageButton
import arc.scene.ui.ScrollPane
import arc.scene.ui.TextButton
import arc.scene.ui.TextField
import arc.scene.ui.layout.Cell
import arc.scene.ui.layout.Scl
import arc.scene.ui.layout.Table
import arc.struct.Seq
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.graphics.Pal
import mindustry.type.Item
import mindustry.type.Planet
import mindustry.type.Sector
import mindustry.ui.Styles
import mindustry.ui.dialogs.BaseDialog
import java.util.Comparator
import kotlin.math.abs

/**
 * A single window showing every captured sector of the current planet, with the resources it
 * produces, launches (exports) and receives (imports).
 *
 * Sorting is by a single chosen resource: the player picks an item, then the list is ordered by
 * that item's production, launches or receives. Sectors are sorted alphabetically if no item
 * is available.
 *
 * Rates are the ones the game itself records per sector (averaged over the last second of
 * simulation) and are shown per minute by default, like the vanilla sector stats panel. The
 * mod settings can switch them to per second and make the resource values form aligned columns.
 * Sectors with a core but no recorded output are listed as well, so idle bases are visible at a
 * glance.
 */
class SectorProductionOverview : BaseDialog(Core.bundle.get("sectorprod.title", "Sector Production Overview")){

    /** Everything below the sort bar is rebuilt on show / when sorting changes. */
    private val body = Table()
    private val sortBar = Table()
    /** Fixed row above the list that holds the sort bar while it is enabled. */
    private val sortHost = Table()
    private val sortCell: Cell<Table>
    /** Fixed search row above the sort bar. */
    private val searchBar = Table()
    private val searchCell: Cell<Table>
    private var searchField: TextField? = null
    /** Current search text; sector names are matched against it, pinyin included. */
    private var searchQuery = ""
    private val pane: ScrollPane

    private var sortMode = Sort.production
    private var descending = true
    /** Item chosen by the player; null means "pick the most produced item automatically". */
    private var sortItem: Item? = null
    /** Item actually used for sorting this rebuild. */
    private var resolvedItem: Item? = null
    /** Items offered in the resource picker, most relevant first. */
    private val pickerItems = ArrayList<Item>()

    private val sortButtons = ArrayList<Pair<Sort, TextButton>>()
    private var orderButton: ImageButton? = null

    init{
        cont.top()
        searchCell = cont.add(searchBar).left().growX()
        cont.row()
        sortCell = cont.add(sortHost).left().growX()
        cont.row()
        pane = cont.pane(body).grow().top().get()
        pane.setScrollingDisabled(true, false)
        addCloseButton()

        //the search row is created lazily by syncSearchBar, so a hidden row leaves no gap
        shown {
            syncSearchBar()
            rebuild()
        }
    }

    //region search

    /** Builds the search row; the field survives rebuilds so typing is not interrupted. */
    private fun buildSearchBar(){
        searchBar.clear()
        searchBar.left()
        searchBar.margin(4f)

        val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
        val fieldWidth = (screenWidth - 100f).coerceIn(120f, 360f)

        val field = TextField(searchQuery)
        field.setMessageText(Core.bundle.get("sectorprod.search", "Search sectors..."))
        field.setMaxLength(40)
        field.addListener(object : ChangeListener(){
            override fun changed(event: ChangeListener.ChangeEvent?, actor: arc.scene.Element?){
                val text = field.text
                if(searchQuery == text) return
                searchQuery = text
                Core.app.post { rebuild() }
            }
        })
        searchField = field

        searchBar.image(Icon.zoomSmall).size(24f).padRight(6f)
        searchBar.add(field).width(fieldWidth).height(42f).padRight(4f)

        searchBar.button(Icon.cancelSmall, Styles.squarei, Runnable {
            //the text field's change listener refreshes the list
            field.setText("")
        }).size(42f).pad(2f).tooltip("@sectorprod.searchClear")
    }

    /** Applies the display option for the search row; a hidden row leaves no empty gap. */
    private fun syncSearchBar(){
        val visible = SectorProductionDisplay.show(SectorProductionDisplay.Option.searchBar)
        searchCell.pad(if(visible) 3f else 0f)

        if(visible){
            if(searchBar.children.isEmpty) buildSearchBar()
            searchBar.visible = true
            return
        }

        //clear the children as well, since an invisible table still occupies its cell
        searchBar.visible = false
        searchBar.clear()

        if(searchQuery.isNotEmpty()){
            searchQuery = ""
            searchField?.setText("")
        }
        searchField = null
    }

    /** @return true when a search text is active. */
    private fun searching(): Boolean = searchQuery.isNotBlank()

    //endregion

    //region sorting

    private enum class Sort(val key: String, val fallback: String){
        alphabetical("sectorprod.sort.name", "Name"),
        production("sectorprod.sort.production", "Production"),
        launch("sectorprod.sort.launch", "Launches"),
        receive("sectorprod.sort.receive", "Receives");

        fun label(): String = Core.bundle.get(key, fallback)
    }

    private fun buildSortBar(){
        sortBar.clear()
        sortBar.left()
        sortBar.margin(4f)
        sortButtons.clear()

        //the sort bar is optional; when hidden its row collapses instead of leaving an empty gap
        sortHost.clear()
        val showSortBar = SectorProductionDisplay.show(SectorProductionDisplay.Option.sortBar)
        sortCell.pad(if(showSortBar) 3f else 0f)
        if(!showSortBar) return

        sortHost.add(sortBar).left().growX()

        val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
        val narrow = screenWidth < 720f
        val modeWidth = ((screenWidth - 24f - (if(narrow) 96f else 190f)) / 4f).coerceIn(44f, 96f)

        if(!narrow){
            sortBar.add("[lightgray]" + Core.bundle.get("sectorprod.sort", "Sort") + ":").padRight(10f)
        }

        addModeButton(Sort.alphabetical, modeWidth)
        addResourceButton(narrow)
        addModeButton(Sort.production, modeWidth)
        addModeButton(Sort.launch, modeWidth)
        addModeButton(Sort.receive, modeWidth)

        orderButton = sortBar.button(Icon.downOpen, Styles.squareTogglei, Runnable {
            descending = !descending
            Core.app.post { rebuild() }
        }).size(44f).pad(2f).tooltip("@sectorprod.order").get()

        updateSortState()
    }

    private fun addModeButton(mode: Sort, width: Float){
        val button = sortBar.button(mode.label(), Styles.flatTogglet, Runnable {
            if(sortMode == mode){
                descending = !descending
            }else{
                sortMode = mode
                descending = mode != Sort.alphabetical
            }
            Core.app.post { rebuild() }
        }).height(44f).minWidth(width).pad(2f).get()

        sortButtons.add(mode to button)
    }

    private fun addResourceButton(narrow: Boolean){
        val item = resolvedItem

        if(item != null){
            sortBar.button(if(narrow) "" else item.localizedName, TextureRegionDrawable(item.uiIcon), Styles.flatTogglet, Runnable {
                openResourcePicker()
            }).height(44f).minWidth(if(narrow) 44f else 130f).pad(2f).tooltip(item.localizedName)
        }else{
            sortBar.button(Core.bundle.get("sectorprod.resource", "Resource"), Styles.flatTogglet, Runnable {
                openResourcePicker()
            }).height(44f).minWidth(if(narrow) 44f else 110f).pad(2f).tooltip("@sectorprod.resourceTip")
        }
    }

    private fun updateSortState(){
        for((mode, button) in sortButtons){
            button.isChecked = sortMode == mode
        }
        orderButton?.image?.setDrawable(if(descending) Icon.downOpen else Icon.upOpen)
    }

    private fun openResourcePicker(){
        if(pickerItems.isEmpty()) return

        val dialog = BaseDialog(Core.bundle.get("sectorprod.resourceTitle", "Sort by resource"))
        dialog.cont.top()

        val width = ((Core.graphics.getWidth() / Scl.scl(1f)) - 60f).coerceIn(240f, 420f)

        dialog.cont.add("[lightgray]" + Core.bundle.get("sectorprod.resourceTip", "Sort sectors by this resource's production, launches or receives."))
            .left().pad(8f).width(width).wrap().row()

        val list = Table()
        list.top().left()

        for(item in pickerItems){
            val button = list.button(item.localizedName, TextureRegionDrawable(item.uiIcon), Styles.flatTogglet, Runnable {
                sortItem = item
                if(sortMode == Sort.alphabetical) sortMode = Sort.production
                dialog.hide()
                Core.app.post { rebuild() }
            }).width(width).height(48f).pad(3f).get()

            button.isChecked = item == resolvedItem
            list.row()
        }

        dialog.cont.pane(list).grow().top()
        dialog.addCloseButton()
        dialog.show()
    }

    private fun sortRows(rows: ArrayList<Row>){
        val mode = sortMode
        val item = resolvedItem
        val desc = descending

        rows.sortWith(Comparator<Row> { a, b ->
            var result: Int

            if(mode == Sort.alphabetical || item == null){
                result = a.sector.name().compareTo(b.sector.name())
            }else{
                val id = item.id.toInt()
                result = when(mode){
                    Sort.alphabetical -> 0
                    Sort.production -> a.production[id].compareTo(b.production[id])
                    Sort.launch -> a.launch[id].compareTo(b.launch[id])
                    Sort.receive -> a.receive[id].compareTo(b.receive[id])
                }
            }

            if(desc) result = -result
            if(result == 0) result = a.sector.name().compareTo(b.sector.name())
            result
        })
    }

    //endregion

    private fun rebuild(){
        body.clear()
        body.top().left()
        body.defaults().left()
        body.margin(12f, 16f, 12f, 16f)
        pane.setScrollY(0f)

        val items = Vars.content.items()
        resolvedItem = null
        pickerItems.clear()

        val planet = currentPlanet()

        if(planet == null){
            buildSortBar()
            body.add("[lightgray]" + Core.bundle.get("sectorprod.noplanet", "No planet is currently open.")).pad(18f)
            return
        }

        val playedSector = currentSector(planet)
        val totalProduction = FloatArray(items.size)
        val totalLaunch = FloatArray(items.size)
        val totalReceive = FloatArray(items.size)
        val rows = ArrayList<Row>()
        val hideIdle = SectorProductionDisplay.show(SectorProductionDisplay.Option.hideIdle)

        for(sector in planet.sectors){
            if(!sector.hasBase()) continue
            if(searching() && !SectorSearch.matches(sector.name(), searchQuery)) continue

            val production = FloatArray(items.size)
            val launch = FloatArray(items.size)
            val receive = FloatArray(items.size)

            val productionTotal = SectorProductionStats.collect(sector.info.production, items, production, totalProduction)
            val launchTotal = SectorProductionStats.collect(sector.info.export, items, launch, totalLaunch)
            val receiveTotal = SectorProductionStats.collect(sector.info.imports, items, receive, totalReceive)
            val isCurrent = sector == playedSector

            if(hideIdle && !isCurrent && production.all { it == 0f } && launch.all { it == 0f } && receive.all { it == 0f }) continue

            rows.add(Row(
                sector, production, launch, receive,
                productionTotal, launchTotal, receiveTotal,
                launch.any { abs(it) >= SectorProductionStats.showThreshold },
                receive.any { abs(it) >= SectorProductionStats.showThreshold },
                isCurrent
            ))
        }

        //how much of each item exists on this planet, used for the automatic sort item and the picker order
        val scores = FloatArray(items.size)
        for(i in 0 until items.size){
            scores[i] = abs(totalProduction[i]) + abs(totalLaunch[i]) + abs(totalReceive[i])
        }

        resolvedItem = sortItem ?: autoItem(items, totalProduction) ?: autoItem(items, scores)
        fillPickerItems(items, scores)
        buildSortBar()

        if(rows.isEmpty()){
            val message = if(searching())
                Core.bundle.get("sectorprod.searchEmpty", "No sector matches the search.")
            else
                Core.bundle.get("sectorprod.none", "No captured sectors on this planet.")
            body.add("[lightgray]" + message).pad(18f)
            return
        }

        //planet header + sector count
        if(SectorProductionDisplay.show(SectorProductionDisplay.Option.header)){
            val head = Table()
            head.left()
            head.image(planetIcon(planet)).size(28f).padRight(8f)
            head.add("[accent]" + planet.localizedName).padRight(8f)
            val count = if(searching())
                Core.bundle.get("sectorprod.countFiltered", "{0} matching sectors")
                    .replace("{0}", rows.size.toString())
            else
                Core.bundle.get("sectorprod.count", "{0} captured sectors")
                    .replace("{0}", rows.size.toString())
            head.add("[lightgray]" + count)
            body.add(head).padTop(2f).row()
        }

        //totals for the whole planet
        val options = SectorProductionStats.options()

        if(SectorProductionDisplay.show(SectorProductionDisplay.Option.totals)){
            SectorProductionStats.addTotalLine(body, Core.bundle.get("sectorprod.total", "Total production"), totalProduction, options)
            if(totalLaunch.any { abs(it) >= SectorProductionStats.showThreshold }) SectorProductionStats.addTotalLine(body, Core.bundle.get("sectorprod.totalLaunch", "Total launches"), totalLaunch, options)
            if(totalReceive.any { abs(it) >= SectorProductionStats.showThreshold }) SectorProductionStats.addTotalLine(body, Core.bundle.get("sectorprod.totalReceive", "Total receives"), totalReceive, options)
        }

        if(SectorProductionDisplay.show(SectorProductionDisplay.Option.note)){
            body.add("[lightgray]" + SectorProductionStats.noteText(options.perSecond))
                .padLeft(6f).padTop(2f).fontScale(0.85f).row()
        }

        sortRows(rows)

        //while the player is inside a sector, that sector stays at the top regardless of sorting
        if(!searching()){
            val currentRow = rows.firstOrNull { it.isCurrent }
            if(currentRow != null && rows[0] !== currentRow){
                rows.remove(currentRow)
                rows.add(0, currentRow)
            }
        }

        val showProduction = SectorProductionDisplay.show(SectorProductionDisplay.Option.production)
        val showLaunch = SectorProductionDisplay.show(SectorProductionDisplay.Option.launch)
        val showReceive = SectorProductionDisplay.show(SectorProductionDisplay.Option.receive)
        val showLinks = SectorProductionDisplay.show(SectorProductionDisplay.Option.links)

        for(row in rows){
            body.add(sectorHeader(row.sector, row.isCurrent)).padTop(10f).tooltip("@sectorprod.jump").row()

            if(showProduction) SectorProductionStats.addSectorLine(body, Core.bundle.get("sectorprod.production", "Output"), row.production, options, null)
            if(showLaunch && row.hasLaunch) SectorProductionStats.addSectorLine(body, Core.bundle.get("sectorprod.launch", "Launch"), row.launch, options, if(showLinks) SectorProductionStats.destinationText(row.sector) else null)
            if(showReceive && row.hasReceive) SectorProductionStats.addSectorLine(body, Core.bundle.get("sectorprod.receive", "Receive"), row.receive, options, if(showLinks) SectorProductionStats.sourcesText(row.sector, planet) else null)
        }
    }

    private fun autoItem(items: Seq<Item>, scores: FloatArray): Item?{
        var index = -1
        var best = 0f

        for(i in 0 until items.size){
            if(scores[i] > best){
                best = scores[i]
                index = i
            }
        }

        return if(index >= 0) items.get(index) else null
    }

    private fun fillPickerItems(items: Seq<Item>, scores: FloatArray){
        val indices = ArrayList<Int>()

        for(i in 0 until items.size){
            if(scores[i] >= SectorProductionStats.showThreshold) indices.add(i)
        }

        if(indices.isEmpty()){
            //nothing is produced anywhere: still let the player choose something
            for(i in 0 until items.size) indices.add(i)
        }else{
            indices.sortByDescending { scores[it] }
        }

        for(i in indices) pickerItems.add(items.get(i))
    }

    private fun sectorHeader(sector: Sector, isCurrent: Boolean): Table{
        val t = Table()
        t.left()
        t.touchable = Touchable.enabled

        val icon = sector.icon()
        t.image(if(icon != null) TextureRegionDrawable(icon) else planetIcon(sector.planet)).size(24f).padRight(6f)
        t.add("[accent]" + sector.name())

        if(isCurrent){
            t.image(Icon.playSmall, Pal.accent).padLeft(8f)
            t.add("[lightgray] " + Core.bundle.get("sectorprod.current", "Current sector")).fontScale(0.9f)
        }

        if(sector.isAttacked() && SectorProductionDisplay.show(SectorProductionDisplay.Option.attacked)){
            t.image(Icon.warningSmall, Pal.remove).padLeft(8f)
        }

        //clicking the name jumps to the sector on the planet map
        t.addListener(object : ClickListener(){
            override fun clicked(event: InputEvent?, x: Float, y: Float){
                jumpTo(sector)
            }
        })

        return t
    }

    /** Closes the overview and centers the planet map on [sector]. */
    private fun jumpTo(sector: Sector){
        hide()

        val planetDialog = Vars.ui.planet
        if(!planetDialog.isShown()){
            planetDialog.show()
        }

        planetDialog.lookAt(sector)
        planetDialog.selectSector(sector)
    }

    private fun planetIcon(planet: Planet): TextureRegionDrawable{
        val icon = planet.icon
        if(icon != null){
            val small = Icon.icons.get(icon + "Small")
            if(small != null) return small
            val big = Icon.icons.get(icon)
            if(big != null) return big
        }
        return Icon.planetSmall
    }

    private fun currentPlanet(): Planet?{
        if(Vars.ui.planet.isShown()) return Vars.ui.planet.state.planet
        if(Vars.state.isGame()) return Vars.state.getPlanet()
        return null
    }

    /** The sector the player is currently playing, if it is on [planet]. */
    private fun currentSector(planet: Planet): Sector?{
        if(!Vars.state.isGame()) return null

        val sector = Vars.state.getSector() ?: return null
        return if(sector.planet == planet && sector.isBeingPlayed()) sector else null
    }

    private class Row(
        val sector: Sector,
        val production: FloatArray,
        val launch: FloatArray,
        val receive: FloatArray,
        val productionTotal: Float,
        val launchTotal: Float,
        val receiveTotal: Float,
        val hasLaunch: Boolean,
        val hasReceive: Boolean,
        val isCurrent: Boolean
    )
}
