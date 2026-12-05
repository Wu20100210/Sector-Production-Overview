package main

import arc.Core
import arc.graphics.Color
import arc.scene.ui.layout.Scl
import arc.scene.ui.layout.Table
import arc.struct.ObjectMap
import arc.struct.Seq
import arc.util.Scaling
import arc.util.Strings
import mindustry.Vars
import mindustry.game.SectorInfo
import mindustry.gen.Iconc
import mindustry.graphics.Pal
import mindustry.type.Item
import mindustry.type.Planet
import mindustry.type.Sector
import kotlin.math.abs

/**
 * Shared rendering of the mod's resource rates.
 *
 * The overview window and the sector stats page both use this object, so units, column
 * alignment, the custom resource order and the red colour for negative rates stay identical
 * everywhere.
 */
object SectorProductionStats{

    /** Rates below this value (items per second) are treated as zero. */
    const val showThreshold = 0.0017f

    /** Options shared by all resource lines of one rebuild. */
    class DisplayOptions(
        val perSecond: Boolean,
        val aligned: Boolean,
        val columns: Int,
        val cellWidth: Float,
        val customOrder: Boolean,
        val order: IntArray
    )

    /** Builds the display options from the current settings and screen size. */
    fun options(): DisplayOptions{
        val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
        val perSecond = SectorProductionSettings.perSecond()
        val aligned = SectorProductionSettings.alignColumns()
        //aligned columns need room for an icon, a value and its unit, so fewer and wider columns are used
        val compactColumns = (((screenWidth - 130f) / 120f).toInt()).coerceIn(2, 6)
        val alignedColumns = (((screenWidth - 180f) / 150f).toInt()).coerceIn(2, 6)
        val columns = if(aligned) alignedColumns else compactColumns
        val cellWidth = if(aligned) ((screenWidth - 180f) / columns).coerceIn(150f, 220f) else 0f
        val customOrder = SectorProductionResourceOrder.isCustom()

        return DisplayOptions(
            perSecond, aligned, columns, cellWidth, customOrder,
            if(customOrder) SectorProductionResourceOrder.orderIds() else IntArray(0)
        )
    }

    /** Fills [out] with per-item means and adds them to [total] when given. Returns the sum of positive means. */
    fun collect(map: ObjectMap<Item, SectorInfo.ExportStat>, items: Seq<Item>, out: FloatArray, total: FloatArray? = null): Float{
        var sum = 0f

        for(i in 0 until items.size){
            val stat = map.get(items.get(i)) ?: continue
            val mean = stat.mean
            if(mean == 0f || mean.isNaN()) continue

            out[i] = mean
            if(total != null) total[i] += mean
            if(mean > 0f) sum += mean
        }

        return sum
    }

    /** Adds a planet-wide total line (accent label) to [table]. */
    fun addTotalLine(table: Table, label: String, rates: FloatArray, options: DisplayOptions){
        val line = Table()
        line.left()
        line.add("[accent]" + label).padRight(8f).top()

        val chips = Table()
        chips.left()
        addChips(chips, rates, true, options)
        line.add(chips).left()

        table.add(line).padLeft(6f).padTop(4f).row()
    }

    /** Adds one labelled resource line to [table]. */
    fun addSectorLine(table: Table, label: String, rates: FloatArray, options: DisplayOptions, extra: String?, indent: Float = 34f, padTop: Float = 0f){
        val line = Table()
        line.left()
        line.add("[lightgray]" + label).width(70f).padRight(4f).top()

        val chips = Table()
        chips.left()
        addChips(chips, rates, false, options)
        line.add(chips).left()

        if(extra != null){
            line.add("[gray]" + extra).padLeft(10f).top()
        }

        table.add(line).padLeft(indent).padTop(padTop).row()
    }

    /** Adds the resource icons and values themselves; empty lines show a "no data" hint. */
    fun addChips(table: Table, rates: FloatArray, sorted: Boolean, options: DisplayOptions){
        val items = Vars.content.items()
        val shown = ArrayList<Int>()

        if(options.customOrder){
            //player-defined order wins over the automatic order, including the rate sorting of totals
            for(index in options.order){
                if(index in rates.indices && abs(rates[index]) >= showThreshold) shown.add(index)
            }
        }else{
            for(i in 0 until items.size){
                if(abs(rates[i]) >= showThreshold) shown.add(i)
            }

            if(sorted) shown.sortByDescending { rates[it] }
        }

        if(shown.isEmpty()){
            table.add("[lightgray]" + Core.bundle.get("sectorprod.nodata", "No production recorded")).padLeft(6f)
            return
        }

        val perSecond = options.perSecond
        val suffix = " " + Core.bundle.get(if(perSecond) "sectorprod.persec" else "sectorprod.perminute", if(perSecond) "/s" else "/min")
        var count = 0

        for(index in shown){
            val item = items.get(index)
            val value = if(perSecond) rates[index] else rates[index] * 60f
            //per-second values need one more decimal to keep the same precision as per-minute rates
            val text = Strings.fixed(value, if(perSecond) 3 else 1) + suffix
            val color = if(value < 0f) Pal.remove else Color.lightGray

            if(options.aligned){
                //each value gets its own fixed-width cell, so the numbers form aligned vertical columns
                val chip = Table()
                chip.left()
                chip.image(item.uiIcon).scaling(Scaling.fit).size(20f).padRight(3f)
                chip.add(text).color(color).width(options.cellWidth - 26f).right()
                table.add(chip).width(options.cellWidth).left()
            }else{
                table.image(item.uiIcon).scaling(Scaling.fit).size(20f).padRight(3f)
                table.add(text).color(color).padRight(12f)
            }

            count++
            if(count % options.columns == 0) table.row()
        }
    }

    /** @return one rate value with its unit, e.g. "-2.5 /min". */
    fun formatRate(mean: Float, perSecond: Boolean): String{
        val value = if(perSecond) mean else mean * 60f
        val suffix = Core.bundle.get(if(perSecond) "sectorprod.persec" else "sectorprod.perminute", if(perSecond) "/s" else "/min")
        //per-second values need one more decimal to keep the same precision as per-minute rates
        return Strings.fixed(value, if(perSecond) 3 else 1) + " " + suffix
    }

    /** Localized note explaining the unit of the displayed rates. */
    fun noteText(perSecond: Boolean): String{
        val unit = if(perSecond)
            Core.bundle.get("sectorprod.unit.persec", "per second")
        else
            Core.bundle.get("sectorprod.unit.perminute", "per minute")

        return Core.bundle.get("sectorprod.note", "Rates are shown {0}, based on each sector's last recorded stats.").replace("{0}", unit)
    }

    /** Where [sector] currently launches its exports to. */
    fun destinationText(sector: Sector): String?{
        val destination = sector.info.destination ?: return null
        if(!destination.hasBase()) return null
        return Iconc.rightOpen + " " + destination.name()
    }

    /** Which sectors currently launch exports to [sector]. */
    fun sourcesText(sector: Sector, planet: Planet): String?{
        val names = ArrayList<String>()
        sector.info.eachImport(planet) { other -> names.add(other.name()) }

        if(names.isEmpty()) return null

        val shown = if(names.size > 3) names.subList(0, 3).joinToString(", ") + "..." else names.joinToString(", ")
        return Iconc.leftOpen + " " + shown
    }

    /** @return every item whose recorded production is negative (most negative first). */
    fun negativeProduction(sector: Sector): ArrayList<Pair<Item, Float>>{
        val out = ArrayList<Pair<Item, Float>>()
        val items = Vars.content.items()

        for(i in 0 until items.size){
            val stat = sector.info.production.get(items.get(i)) ?: continue
            val mean = stat.mean
            if(mean.isNaN() || mean >= -showThreshold) continue
            out.add(items.get(i) to mean)
        }

        out.sortBy { it.second }
        return out
    }
}
