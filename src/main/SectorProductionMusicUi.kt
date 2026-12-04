package main

import arc.Core
import arc.files.Fi
import arc.scene.ui.ScrollPane
import arc.scene.ui.Slider
import arc.scene.ui.layout.Scl
import arc.scene.ui.layout.Table
import arc.util.Log
import mindustry.Vars
import mindustry.gen.Icon
import mindustry.ui.FileChooser
import mindustry.ui.Styles
import mindustry.ui.dialogs.BaseDialog

/**
 * The local music player window: track list, transport controls, volume and the lyrics panel.
 *
 * The window is rebuilt when the playlist or the current track changes; the lyric line and the
 * progress bar refresh themselves every frame through [arc.scene.Element.update], so playback
 * stays smooth without rebuilding the scene graph.
 */
object SectorProductionMusicUi{

    private var player: PlayerDialog? = null

    /** Opens the player, creating it on first use. */
    fun showDialog(){
        if(player == null) player = PlayerDialog()
        player?.let {
            it.refresh()
            it.show()
        }
    }

    /** Refreshes the open window, e.g. after the playlist changed. */
    fun refresh(){
        player?.let { if(it.isShown) it.refresh() }
    }

    /**
     * Adds a picked file to the playlist by its own path.
     *
     * The file is never copied or moved: it is opened from where it already lives when playback
     * starts, which is what makes both the desktop and Android file pickers usable without
     * touching the music folder.
     */
    private fun addPickedFile(file: Fi){
        try{
            //read the picked file through its stream; on Android this also turns a content URI
            //into a real cache file, which is what both the engine and the lyric reader need
            val real = SectorProductionMusic.materialize(file)

            if(real == null){
                Vars.ui.showErrorMessage(Core.bundle.get("sectorprod.music.missing",
                    "This file is no longer available."))
                return
            }

            if(SectorProductionMusic.isUnsupportedFormat(real)){
                Vars.ui.showErrorMessage(Core.bundle.get("sectorprod.music.unsupported",
                    "This audio format cannot be played by the game's audio engine. Convert it to MP3, OGG or WAV first."))
                return
            }

            SectorProductionMusic.addTrack(real)

            if(!SectorProductionMusic.playFile(real)){
                Vars.ui.showErrorMessage(Core.bundle.get("sectorprod.music.addFailed",
                    "Could not open this file as audio."))
            }

            refresh()
        }catch(e: Throwable){
            Log.err("Failed to add audio file", e)
            Vars.ui.showErrorMessage(Core.bundle.get("sectorprod.music.addFailed",
                "Could not open this file as audio."))
        }
    }

    /** Shows the right explanation for a track that could not be played. */
    private fun reportPlayFailure(file: Fi){
        val message = if(SectorProductionMusic.isUnsupportedFormat(file)){
            Core.bundle.get("sectorprod.music.unsupported",
                "This audio format cannot be played by the game's audio engine. Convert it to MP3, OGG or WAV first.")
        }else{
            Core.bundle.get("sectorprod.music.addFailed", "Could not open this file as audio.")
        }

        Vars.ui.showErrorMessage(message)
    }

    private class PlayerDialog : BaseDialog(Core.bundle.get("sectorprod.music.title", "Local music")){

        private val list = Table()
        private val lyricPanel = Table()
        private val head = Table()
        private var lyricPane: ScrollPane? = null
        private var lastLyric: String? = null

        init{
            cont.top()
            build()
        }

        /** Rebuilds the whole window; cheap enough for a dialog with a few dozen tracks. */
        fun refresh(){
            build()
        }

        private fun build(){
            cont.clear()

            val screenWidth = Core.graphics.getWidth() / Scl.scl(1f)
            val screenHeight = Core.graphics.getHeight() / Scl.scl(1f)
            val width = (screenWidth - 60f).coerceIn(320f, 620f)
            val listHeight = (screenHeight * 0.26f).coerceIn(110f, 240f)
            val lyricHeight = (screenHeight * 0.24f).coerceIn(100f, 220f)

            SectorProductionMusic.refreshPlaylist()

            head.clear()
            buildHead(width)
            cont.add(head).width(width).left().row()

            //seek bar
            val slider = Slider(0f, 1f, 0.0005f, false)
            slider.moved { value ->
                val length = SectorProductionMusic.currentLength()
                if(length > 0f) SectorProductionMusic.seekTo(value * length)
            }
            slider.update {
                if(!slider.isDragging) slider.setValue(fraction())
            }
            cont.add(slider).width(width).height(30f).padTop(6f).row()
            cont.add(Core.bundle.get("sectorprod.music.lyrics", "Lyrics"))
                .left().padTop(8f).padLeft(4f).row()
            lyricPane = cont.pane(lyricPanel).width(width).height(lyricHeight).top().left().get()
            lyricPane?.setScrollingDisabled(true, false)
            buildLyrics()

            cont.add(Core.bundle.get("sectorprod.music.playlist", "Playlist"))
                .left().padTop(8f).padLeft(4f).row()
            cont.pane(list).width(width).height(listHeight).top().left().get()
                .setScrollingDisabled(true, false)
            buildList(width)

            buildButtons()

            //the lyric highlight follows playback while the window stays open
            lyricPanel.update { updateLyric() }
        }

        private fun fraction(): Float{
            val length = SectorProductionMusic.currentLength()
            if(length <= 0f) return 0f
            return (SectorProductionMusic.currentPosition() / length).coerceIn(0f, 1f)
        }

        private fun buildHead(width: Float){
            head.left()

            val name = SectorProductionMusic.currentName()
            if(name != null){
                head.add("[accent]" + name).left().ellipsis(true).row()
            }else{
                head.add("[lightgray]" + Core.bundle.get("sectorprod.music.none", "No track loaded")).left().row()
            }

            head.label { timeText() }.left().row()

            head.add("[gray]" + Core.bundle.format("sectorprod.music.folder", SectorProductionMusic.musicFolder().absolutePath()))
                .fontScale(0.75f).left().wrap().width(width).row()
        }

        private fun timeText(): String{
            val position = formatTime(SectorProductionMusic.currentPosition())
            val length = formatTime(SectorProductionMusic.currentLength())
            return "[lightgray]$position / $length"
        }

        private fun formatTime(seconds: Float): String{
            if(seconds <= 0f || seconds.isNaN()) return "0:00"
            val total = seconds.toInt()
            return "%d:%02d".format(total / 60, total % 60)
        }

        private fun buildList(width: Float){
            list.clear()
            list.top().left()

            val files = SectorProductionMusic.playlistFiles()
            if(files.isEmpty()){
                list.add("[lightgray]" + Core.bundle.get("sectorprod.music.empty",
                    "No audio files yet. Use the add button, or put ogg/mp3/wav/flac files into the music folder."))
                    .width(width - 20f).wrap().left().pad(8f)
                return
            }

            val currentName = SectorProductionMusic.currentName()
            val folder = SectorProductionMusic.musicFolder().absolutePath()

            for(file in files){
                val title = SectorProductionMusic.displayName(file)
                val playing = title == currentName
                val supported = !SectorProductionMusic.isUnsupportedFormat(file)
                val label = (if(playing) "[accent]" else "[lightgray]") + title

                val row = Table()
                row.left()
                row.button(label, Styles.flatTogglet, Runnable {
                    if(!supported){
                        SectorProductionMusicUi.reportPlayFailure(file)
                    }else if(!SectorProductionMusic.playFile(file)){
                        SectorProductionMusicUi.reportPlayFailure(file)
                    }
                    refresh()
                }).width(width - 78f).height(44f).left().pad(2f)

                //mark containers the game cannot decode, so the list explains itself
                if(!supported){
                    row.image(Icon.warningSmall, mindustry.graphics.Pal.remove)
                        .size(20f).padLeft(4f).tooltip("@sectorprod.music.unsupported")
                }

                //files added by hand can be removed from the list; folder files stay
                if(!file.absolutePath().startsWith(folder)){
                    row.button(Icon.trashSmall, Styles.squarei, Runnable {
                        SectorProductionMusic.removeTrack(file)
                        refresh()
                    }).size(44f).pad(2f).tooltip("@sectorprod.music.remove")
                }

                list.add(row).width(width - 20f).left().row()
            }
        }

        private fun buildLyrics(){
            lyricPanel.clear()
            lyricPanel.top().left()
            lastLyric = null

            val lines = SectorProductionMusic.lyricsOfCurrent()
            if(lines.isEmpty()){
                lyricPanel.add("[gray]" + Core.bundle.get("sectorprod.music.noLyrics",
                    "No lyrics found for this track. Playback continues normally.")).left().pad(8f)
                return
            }

            val timed = lines.any { it.time >= 0f }

            for(line in lines){
                lyricPanel.add((if(timed) "[gray]" else "[lightgray]") + line.text)
                    .left().wrap().width(440f).pad(2f).row()
            }
        }

        /** Highlights the line that matches the playback position, rebuilding only the panel. */
        private fun updateLyric(){
            val line = SectorProductionMusic.lyricAt(SectorProductionMusic.currentPosition())
            if(line == lastLyric) return

            lastLyric = line
            val lines = SectorProductionMusic.lyricsOfCurrent()
            if(lines.isEmpty()) return

            lyricPanel.clear()
            lyricPanel.top().left()

            for(entry in lines){
                val active = line != null && entry.text == line
                val color = when{
                    active -> "[accent]"
                    entry.time >= 0f -> "[gray]"
                    else -> "[lightgray]"
                }

                lyricPanel.add(color + entry.text).left().wrap().width(440f).pad(2f).row()
            }

            lyricPane?.layout()
        }

        private fun buildButtons(){
            buttons.clear()
            buttons.defaults().size(56f, 56f)

            buttons.button(Icon.left, Styles.squarei, Runnable { SectorProductionMusic.previous() })
                .tooltip("@sectorprod.music.previous")

            val playButton = buttons.button(Icon.play, Styles.squarei, Runnable {
                if(SectorProductionMusic.hasTrack()) SectorProductionMusic.togglePause() else SectorProductionMusic.play()
            }).get()
            playButton.update {
                val icon = if(SectorProductionMusic.isPlaying()) Icon.pause else Icon.play
                if(playButton.image.drawable !== icon) playButton.image.setDrawable(icon)
            }
            buttons.button(Icon.right, Styles.squarei, Runnable { SectorProductionMusic.next() })
                .tooltip("@sectorprod.music.next")

            buttons.button(Icon.refresh, Styles.squarei, Runnable {
                SectorProductionMusic.refreshPlaylist()
                refresh()
            }).tooltip("@sectorprod.music.refresh")

            buttons.button(Icon.download, Styles.squarei, Runnable { openImport() })
                .tooltip("@sectorprod.music.add")

            val volume = Slider(0f, 1f, 0.01f, false)
            volume.setValue(SectorProductionMusic.trackVolume())
            volume.moved { value -> SectorProductionMusic.setVolume(value) }
            buttons.add(volume).width(110f).height(40f).padLeft(6f).padRight(6f)

            addCloseButton(120f)
        }

        private fun openImport(){
            try{
                val extensions = SectorProductionMusic.extensions
                FileChooser.open(*extensions).submit { file ->
                    if(file != null) addPickedFile(file)
                }
            }catch(e: Throwable){
                Log.err("Failed to open the file picker", e)
                Vars.ui.showErrorMessage(Core.bundle.get("sectorprod.music.pickerFailed",
                    "Could not open the file picker. Put the audio file into the music folder instead."))
            }
        }
    }
}
