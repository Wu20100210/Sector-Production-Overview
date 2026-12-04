package main

import arc.Core
import arc.graphics.Color
import arc.scene.ui.layout.Scl
import arc.util.Http
import arc.util.Timer
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.ui.dialogs.BaseDialog

/**
 * Checks the release repository for a newer version and shows a small update dialog.
 *
 * The version is read from the release repository's mod.hjson. GitHub is accessed through
 * https://gh-proxy.com by default (the player can disable it in settings); the direct GitHub
 * address is used automatically when the mirror fails.
 */
object SectorProductionUpdateChecker{

    private const val releasesRepo = "Wu20100210/Sector-Production-Overview"
    private const val remoteVersionUrl = "https://raw.githubusercontent.com/$releasesRepo/master/mod.hjson"
    private const val downloadUrl = "https://github.com/$releasesRepo/releases/latest/download/Sector-Production-Overview.jar"
    private const val mirrorPrefix = "https://gh-proxy.com/"

    private val versionPattern = Regex("""(?m)^\s*version\s*:\s*["']?([0-9A-Za-z._+-]+)""")

    @Volatile
    private var checking = false

    /** Queues an automatic check a few seconds after startup so the menu can finish loading. */
    fun autoCheck(){
        Timer.schedule(Runnable { check(false) }, 3f)
    }

    fun check(manual: Boolean){
        if(!manual && !SectorProductionSettings.updateCheck()) return
        if(checking){
            if(manual) toast(Core.bundle.get("sectorprod.update.checking", "Checking for updates..."))
            return
        }
        checking = true

        if(manual) toast(Core.bundle.get("sectorprod.update.checking", "Checking for updates..."))

        val mirror = SectorProductionSettings.updateMirror()
        val primary = if(mirror) mirrorPrefix + remoteVersionUrl else remoteVersionUrl
        val fallback = if(mirror) remoteVersionUrl else mirrorPrefix + remoteVersionUrl
        val current = currentVersion()
        val skipped = SectorProductionSettings.skippedUpdate()

        fetch(primary, fallback) { text ->
            checking = false
            handleResponse(text, current, skipped, manual)
        }
    }

    /** Requests text from [url]; if that fails or returns a bad status, tries [fallback] once. */
    private fun fetch(url: String, fallback: String?, callback: (String?) -> Unit){
        Http.get(url).timeout(10000).error {
            if(fallback != null) fetch(fallback, null, callback) else callback(null)
        }.submit { response ->
            if(response.status.code in 200..299){
                callback(response.resultAsString)
            }else if(fallback != null){
                fetch(fallback, null, callback)
            }else{
                callback(null)
            }
        }
    }

    private fun handleResponse(text: String?, current: String, skipped: String, manual: Boolean){
        val latest = text?.let { parseVersion(it) }

        if(latest == null){
            if(manual) toast(Core.bundle.get("sectorprod.update.failed", "Update check failed. Please try again later."))
            return
        }

        if(isNewer(latest, current)){
            //always report the result of a manual check, even for a version the player skipped before
            if(manual){
                toast(Core.bundle.format("sectorprod.update.found", latest, current))
                Core.app.post { showDialog(current, latest) }
            }else if(latest != skipped){
                Core.app.post { showDialog(current, latest) }
            }
        }else if(manual){
            toast(Core.bundle.format("sectorprod.update.upToDate", current))
        }
    }

    private fun currentVersion(): String{
        val loaded = Vars.mods.getMod(SectorProductionMod::class.java)
        return loaded?.meta?.version?.trim().orEmpty().ifEmpty { "0" }
    }

    private fun parseVersion(text: String): String? = versionPattern.find(text)?.groupValues?.get(1)

    private fun isNewer(remote: String, current: String): Boolean{
        val remoteParts = numericParts(remote) ?: return false
        val currentParts = numericParts(current) ?: return false
        val size = maxOf(remoteParts.size, currentParts.size)

        for(i in 0 until size){
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if(r != c) return r > c
        }

        return false
    }

    private fun numericParts(version: String): IntArray?{
        val clean = version.trim().removePrefix("v").removePrefix("V")
            .substringBefore('-').substringBefore('+')
        if(clean.isEmpty()) return null

        val parts = clean.split('.').map { it.toIntOrNull() ?: return null }
        return if(parts.isEmpty()) null else parts.toIntArray()
    }

    private fun showDialog(current: String, latest: String){
        val dialog = BaseDialog(Core.bundle.get("sectorprod.update.title", "Update available"))
        dialog.cont.top()

        val width = ((Core.graphics.getWidth() / Scl.scl(1f)) - 80f).coerceIn(300f, 520f)

        dialog.cont.add(Core.bundle.get("sectorprod.update.message", "A new version of Sector Production Overview is available."))
            .width(width).wrap().left().pad(10f).row()
        dialog.cont.add(Core.bundle.format("sectorprod.update.current", current))
            .width(width).left().padLeft(10f).color(Color.lightGray).row()
        dialog.cont.add("[accent]" + Core.bundle.format("sectorprod.update.latest", latest))
            .width(width).left().padLeft(10f).padBottom(10f).row()

        dialog.buttons.button(Core.bundle.get("sectorprod.update.download", "Download update"), Icon.download, Runnable {
            Core.app.openURI(downloadLink())
        }).size(190f, 64f)

        dialog.buttons.button(Core.bundle.get("sectorprod.update.skip", "Skip this version"), Icon.undo, Runnable {
            SectorProductionSettings.skipUpdate(latest)
            dialog.hide()
        }).size(190f, 64f)

        dialog.addCloseButton(190f)
        dialog.show()
    }

    private fun downloadLink(): String{
        return if(SectorProductionSettings.updateMirror()) mirrorPrefix + downloadUrl else downloadUrl
    }

    private fun toast(message: String){
        Core.app.post { Vars.ui.showInfoToast(message, 2f) }
    }
}
