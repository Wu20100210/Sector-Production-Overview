package main

import arc.Core
import arc.files.Fi
import arc.files.ZipFi
import arc.graphics.Color
import arc.scene.ui.layout.Scl
import arc.util.Http
import arc.util.Log
import arc.util.Timer
import arc.util.io.Streams
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.ui.dialogs.BaseDialog

/**
 * Checks the release repository for a newer version and shows a small update dialog.
 *
 * The version is read from the release repository's mod.hjson. GitHub is accessed through
 * https://gh-proxy.com by default (the player can disable it in settings); the direct GitHub
 * address is used automatically when the mirror fails.
 *
 * The update itself is downloaded and installed by the game: the new jar is fetched with
 * progress, validated, and copied over the installed mod file. A restart is required because
 * the currently loaded classes cannot be replaced at runtime.
 */
object SectorProductionUpdateChecker{

    private const val releasesRepo = "Wu20100210/Sector-Production-Overview"
    private const val remoteVersionUrl = "https://raw.githubusercontent.com/$releasesRepo/master/mod.hjson"
    private const val downloadUrl = "https://github.com/$releasesRepo/releases/latest/download/Sector-Production-Overview.jar"

    private val versionPattern = Regex("""(?m)^\s*version\s*:\s*["']?([0-9A-Za-z._+-]+)""")
    private val namePattern = Regex("""(?m)^\s*name\s*:\s*["']?([0-9A-Za-z._+-]+)""")

    @Volatile
    private var checking = false
    @Volatile
    private var downloading = false
    /** Incremented for every check so stale replies from an older request can be ignored. */
    private var checkGeneration = 0

    /** Queues an automatic check a few seconds after startup so the menu can finish loading. */
    fun autoCheck(){
        Timer.schedule(Runnable { check(false) }, 3f)
    }

    fun check(manual: Boolean){
        if(!manual && !SectorProductionSettings.updateCheck()) return
        if(checking){
            if(manual) showInfoDialog(
                Core.bundle.get("sectorprod.update.checkingTitle", "Checking for updates"),
                Core.bundle.get("sectorprod.update.checking", "Checking for updates...")
            )
            return
        }
        checking = true
        val generation = ++checkGeneration

        if(manual){
            //on mobile the settings page is opened over the menu, where the game's own toast is
            //removed instantly, so a dialog is used to make the check visibly start
            showCheckingDialog()
            startTimeout(generation)
        }

        val mirror = SectorProductionSettings.updateMirror()
        val prefix = mirrorPrefix()
        val primary = if(mirror) prefix + remoteVersionUrl else remoteVersionUrl
        val fallback = if(mirror) remoteVersionUrl else prefix + remoteVersionUrl
        val current = currentVersion()
        val skipped = SectorProductionSettings.skippedUpdate()

        fetch(primary, fallback) { text ->
            //ignore a late reply that belongs to a check which already timed out
            if(generation != checkGeneration) return@fetch

            checking = false
            handleResponse(text, current, skipped, manual)
        }
    }

    /** Reports a failure when a manual check never completes (slow or blocked network). */
    private fun startTimeout(generation: Int){
        Timer.schedule(Runnable {
            if(checking && generation == checkGeneration){
                checking = false
                hideCheckingDialog()
                showInfoDialog(
                    Core.bundle.get("sectorprod.update.resultTitle", "Update check"),
                    Core.bundle.get("sectorprod.update.failed", "Update check failed. Please try again later.")
                )
            }
        }, 25f)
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

        hideCheckingDialog()

        if(latest == null){
            if(manual) showInfoDialog(
                Core.bundle.get("sectorprod.update.resultTitle", "Update check"),
                Core.bundle.get("sectorprod.update.failed", "Update check failed. Please try again later.")
            )
            return
        }

        if(isNewer(latest, current)){
            //always report the result of a manual check, even for a version the player skipped before
            if(manual || latest != skipped){
                Core.app.post { showDialog(current, latest) }
            }
        }else if(manual){
            showInfoDialog(
                Core.bundle.get("sectorprod.update.resultTitle", "Update check"),
                Core.bundle.format("sectorprod.update.upToDate", current)
            )
        }
    }

    //region checking dialog

    private var checkingDialog: BaseDialog? = null

    /** Shows a small "checking" dialog; it is replaced by the result when the request finishes. */
    private fun showCheckingDialog(){
        Core.app.post {
            dismissCheckingDialog()

            val dialog = BaseDialog(Core.bundle.get("sectorprod.update.checkingTitle", "Checking for updates"))
            dialog.cont.add("[lightgray]" + Core.bundle.get("sectorprod.update.checking", "Checking for updates..."))
                .pad(18f)
            dialog.addCloseButton()

            checkingDialog = dialog
            dialog.show()
        }
    }

    private fun hideCheckingDialog(){
        Core.app.post { dismissCheckingDialog() }
    }

    /** Hides the checking dialog; must run on the render thread. */
    private fun dismissCheckingDialog(){
        checkingDialog?.let { if(it.isShown) it.hide() }
        checkingDialog = null
    }

    /** A simple result dialog, used where the game's toast would be removed immediately. */
    private fun showInfoDialog(title: String, message: String){
        Core.app.post {
            val dialog = BaseDialog(title)
            val width = ((Core.graphics.getWidth() / Scl.scl(1f)) - 80f).coerceIn(280f, 520f)

            dialog.cont.add(message).width(width).wrap().left().pad(18f)
            dialog.addCloseButton()
            dialog.show()
        }
    }

    //endregion

    /**
     * @return the configured mirror prefix with a trailing slash, or the built-in default when the
     * player restored the defaults or typed something that is not a usable URL.
     */
    private fun mirrorPrefix(): String{
        val raw = SectorProductionSettings.updateMirrorUrl().trim()
        if(raw.isEmpty()) return SectorProductionSettings.defaultMirrorUrl

        val withScheme = if(raw.contains("://")) raw else "https://$raw"
        return if(withScheme.endsWith("/")) withScheme else "$withScheme/"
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
            dialog.hide()
            download(latest)
        }).size(190f, 64f)

        dialog.buttons.button(Core.bundle.get("sectorprod.update.skip", "Skip this version"), Icon.undo, Runnable {
            SectorProductionSettings.skipUpdate(latest)
            dialog.hide()
        }).size(190f, 64f)

        dialog.addCloseButton(190f)
        dialog.show()
    }

    //region in-game download

    private var progress = 0f
    @Volatile
    private var cancelled = false

    /** Downloads the latest jar into the game's temp folder, then installs it. */
    private fun download(latest: String){
        if(downloading){
            showInfoDialog(
                Core.bundle.get("sectorprod.update.noticeTitle", "Update"),
                Core.bundle.get("sectorprod.update.downloading", "Downloading update...")
            )
            return
        }
        downloading = true
        progress = 0f
        cancelled = false

        val mirror = SectorProductionSettings.updateMirror()
        val prefix = mirrorPrefix()
        val primary = if(mirror) prefix + downloadUrl else downloadUrl
        val fallback = if(mirror) downloadUrl else prefix + downloadUrl
        val target = Vars.tmpDirectory.child("sectorprod-update.jar")
        if(target.exists()) target.delete()

        Core.app.post {
            Vars.ui.loadfrag.show(Core.bundle.get("sectorprod.update.downloading", "Downloading update..."))
            Vars.ui.loadfrag.setProgress { progress }
            Vars.ui.loadfrag.setButton {
                cancelled = true
                Vars.ui.loadfrag.hide()
            }
        }

        fetchFile(primary, fallback, target) { ok ->
            downloading = false
            Core.app.post {
                Vars.ui.loadfrag.hide()

                if(!ok || cancelled){
                    target.delete()
                    if(!cancelled) showInfoDialog(
                        Core.bundle.get("sectorprod.update.noticeTitle", "Update"),
                        Core.bundle.get("sectorprod.update.downloadFailed", "Download failed. Please try again later.")
                    )
                    return@post
                }

                val meta = readModMeta(target)
                if(meta == null){
                    target.delete()
                    showInfoDialog(
                        Core.bundle.get("sectorprod.update.noticeTitle", "Update"),
                        Core.bundle.get("sectorprod.update.invalid", "The downloaded file is not a valid mod jar.")
                    )
                    return@post
                }

                install(target, latest)
            }
        }
    }

    /** Downloads [url] to [target], retrying once with [fallback]. */
    private fun fetchFile(url: String, fallback: String?, target: Fi, callback: (Boolean) -> Unit){
        Http.get(url).timeout(60000).error {
            if(fallback != null) fetchFile(fallback, null, target, callback) else callback(false)
        }.submit { response ->
            if(response.status.code !in 200..299){
                if(fallback != null) fetchFile(fallback, null, target, callback) else callback(false)
                return@submit
            }

            try{
                val length = response.contentLength
                target.write(false).use { out ->
                    Streams.copyProgress(response.resultAsStream, out, length, 4096) { p ->
                        progress = p
                        if(cancelled) throw RuntimeException("cancelled")
                    }
                }
                callback(true)
            }catch(e: Throwable){
                target.delete()
                callback(false)
            }
        }
    }

    /** @return the mod name stored in the downloaded jar, or null if it is not a mod. */
    private fun readModMeta(file: Fi): String?{
        if(!file.exists() || file.length() < 4096) return null

        return try{
            val text = ZipFi(file).child("mod.hjson").readString()
            val name = namePattern.find(text)?.groupValues?.get(1) ?: return null
            if(name == "sector-production-overview") name else null
        }catch(e: Throwable){
            null
        }
    }

    /**
     * Installs the downloaded jar through the game's own mod importer, which replaces the older
     * copy of the same mod (same internal name) and keeps it enabled. If the importer cannot
     * replace the running jar, the file is copied over it directly as a fallback. Either way the
     * new classes are only used after a restart.
     */
    private fun install(downloaded: Fi, latest: String){
        var installed = false

        try{
            Vars.mods.importMod(downloaded, true)
            installed = true
        }catch(e: Throwable){
            Log.err("Failed to import the downloaded update, trying a direct replacement.", e)
        }

        if(!installed){
            installed = replaceInstalledFile(downloaded)
        }

        downloaded.delete()

        if(!installed){
            showInfoDialog(
                Core.bundle.get("sectorprod.update.noticeTitle", "Update"),
                Core.bundle.get("sectorprod.update.installFailed", "Could not install the update. Please download it manually.")
            )
            return
        }

        showRestartDialog(latest)
    }

    /** Copies [downloaded] over the mod file that is currently in use. */
    private fun replaceInstalledFile(downloaded: Fi): Boolean{
        val current = Vars.mods.getMod(SectorProductionMod::class.java)?.file ?: return false
        if(current.isDirectory) return false

        return try{
            //the loaded jar has to be removed first, which may fail while the game holds it
            if(current.exists() && !current.delete()) return false
            downloaded.copyTo(current)
            true
        }catch(e: Throwable){
            Log.err("Failed to replace the installed mod file.", e)
            false
        }
    }

    private fun showRestartDialog(latest: String){
        val dialog = BaseDialog(Core.bundle.get("sectorprod.update.installedTitle", "Update installed"))
        dialog.cont.top()

        val width = ((Core.graphics.getWidth() / Scl.scl(1f)) - 80f).coerceIn(300f, 520f)

        dialog.cont.add(Core.bundle.format("sectorprod.update.installed", latest))
            .width(width).wrap().left().pad(10f).row()
        dialog.cont.add("[lightgray]" + Core.bundle.get("sectorprod.update.restartHint",
            "Restart the game to finish updating."))
            .width(width).wrap().left().pad(10f).fontScale(0.9f).row()

        dialog.buttons.button(Core.bundle.get("sectorprod.update.restart", "Restart now"), Icon.refresh, Runnable {
            Core.app.exit()
        }).size(190f, 64f)

        dialog.addCloseButton(190f)
        dialog.show()
    }

    //endregion
}
