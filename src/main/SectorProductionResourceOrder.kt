package main

import arc.Core
import arc.scene.style.TextureRegionDrawable
import arc.scene.ui.ScrollPane
import arc.scene.ui.layout.Scl
import arc.scene.ui.layout.Table
import arc.util.Scaling
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.type.Item
import mindustry.ui.Styles
import mindustry.ui.dialogs.BaseDialog

/**
 * Lets the player choose the order in which resources are listed in the overview.
 *
 * The order is stored as a comma separated list of item names, so it survives restarts and keeps
 * working when new items are added: unknown names are skipped and new items are appended at the
 * end in vanilla order.
 *
 * The dialog uses arrow buttons instead of dragging, so it also works reliably with a mouse and
 * on small touch screens.
 */
object SectorProductionResourceOrder{

    private const val orderKey = "sectorprod-resource-order"

    /** @return true if a custom order has been saved. */
    fun isCustom(): Boolean = Core.settings.getString(orderKey, "").isNotEmpty()

    /** @return every item, exactly once, in the display order. */
    fun currentOrder(): ArrayList<Item>{
        val items = Vars.content.items()
        val known = HashMap<String, Item>()
        for(item in items) known[item.name] = item

        val order = ArrayList<Item>()
        val seen = HashSet<String>()
        val saved = Core.settings.getString(orderKey, "")

        if(saved.isNotEmpty()){
            for(name in saved.split(",")){
                val item = known[name.trim()] ?: continue
                if(seen.add(item.name)) order.add(item)
            }
        }

        //append items that are new or were missing from the saved list
        for(item in items){
            if(seen.add(item.name)) order.add(item)
        }

        return order
    }

    /** @return item ids in display order, usable as indices into the per-item rate arrays. */
    fun orderIds(): IntArray = currentOrder().map { it.id.toInt() }.toIntArray()

    fun save(order: List<Item>){
        Core.settings.put(orderKey, order.joinToString(",") { it.name })
    }

    fun reset(){
        Core.settings.remove(orderKey)
    }

    fun showDialog(){
        ReorderDialog().show()
    }

    private class ReorderDialog : BaseDialog(Core.bundle.get("sectorprod.resourceOrder.title", "Custom resource order")){

        private val order = currentOrder()
        private val list = Table()
        private val pane: ScrollPane

        init{
            cont.top()

            val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
            val screenHeight = Core.graphics.getHeight() / Scl.scl(1f)
            val width = (screenWidth - 60f).coerceIn(300f, 460f)
            val height = (screenHeight * 0.55f).coerceIn(240f, 620f)

            cont.add("[lightgray]" + Core.bundle.get("sectorprod.resourceOrder.info",
                "Resources are listed in this order in the total, output, launch and receive lines. Use the arrow buttons to move a resource."))
                .width(width).wrap().left().pad(8f).fontScale(0.9f).row()

            pane = cont.pane(list).width(width).height(height).top().get()
            pane.setScrollingDisabled(true, false)

            refresh()

            buttons.button(Core.bundle.get("sectorprod.resourceOrder.reset", "Reset order"), Icon.undo, Runnable { resetOrder() })
                .size(210f, 64f)
            addCloseButton()
        }

        private fun refresh(){
            val scroll = if(pane.maxY > 0f) pane.scrollY / pane.maxY else 0f

            list.clearChildren()
            list.top().left()

            for((index, item) in order.withIndex()){
                val row = Table()
                row.left()

                row.image(TextureRegionDrawable(item.uiIcon)).scaling(Scaling.fit).size(24f).pad(2f).padRight(8f)
                row.add(item.localizedName).left().growX().minWidth(120f)

                row.button(Icon.upOpen, Styles.squarei, Runnable {
                    move(index, index - 1)
                }).size(38f).padLeft(4f).tooltip("@sectorprod.resourceOrder.up")

                row.button(Icon.downOpen, Styles.squarei, Runnable {
                    move(index, index + 1)
                }).size(38f).padLeft(4f).tooltip("@sectorprod.resourceOrder.down")

                list.add(row).growX().pad(2f).row()
            }

            //keep the scroll position across reorders; layout has to happen first
            Core.app.post { pane.setScrollPercentY(scroll) }
        }

        private fun move(from: Int, to: Int){
            if(to !in order.indices) return

            order.add(to, order.removeAt(from))
            SectorProductionResourceOrder.save(order)
            //rebuild after the click has been processed, since the clicked button is part of the list
            Core.app.post { refresh() }
        }

        private fun resetOrder(){
            SectorProductionResourceOrder.reset()
            order.clear()
            order.addAll(SectorProductionResourceOrder.currentOrder())
            refresh()
        }
    }
}
