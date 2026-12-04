package main

import arc.Core
import arc.audio.Music
import arc.files.Fi
import arc.util.Log
import arc.util.Timer
import mindustry.Vars

/**
 * Plays local audio files from a folder inside the game's data directory.
 *
 * Audio is decoded by the game's own SoLoud stream loader, so every format Mindustry can play
 * works the same way here (wav, ogg, mp3, flac). The file picker and the folder listing both run
 * on the desktop and on Android, because the folder lives in the data directory, which is
 * writable on both platforms.
 *
 * Track metadata is read from the file bytes without any external library: ID3v2 frames for
 * embedded lyrics (USLT/SYLT), `LYRICS`/`UNSYNCEDLYRICS` Vorbis comments for OGG/FLAC, and an
 * `.lrc` file next to the audio file as a fallback.
 */
object SectorProductionMusic{

    /** Folder inside the data directory that holds the tracks. */
    const val folderName = "music"

    /** Extensions the game's decoder is expected to handle. */
    val extensions = arrayOf("ogg", "mp3", "wav", "flac", "m4a")

    private var current: Music? = null
    private var currentFile: Fi? = null
    private var volume = 0.8f
    private var playlist = ArrayList<Fi>()
    private var playlistIndex = -1
    private var shuffle = false
    private var repeat = true

    /** Parsed lyrics of the current track, empty when the file has none. */
    private var lyrics: List<LyricLine> = emptyList()
    private var lyricTimer: Timer.Task? = null

    /** A single lyric line, with its time in seconds when the file provides one. */
    class LyricLine(val time: Float, val text: String)

    /** @return the folder that holds local tracks; it is created on first access. */
    fun musicFolder(): Fi{
        val folder = Core.settings.getDataDirectory().child(folderName)
        if(!folder.exists()) folder.mkdirs()
        return folder
    }

    fun isPlaying(): Boolean = current?.isPlaying() == true

    fun hasTrack(): Boolean = currentFile != null

    fun currentName(): String? = currentFile?.nameWithoutExtension()

    fun currentPosition(): Float = current?.position ?: 0f

    fun currentLength(): Float = current?.length ?: 0f
    fun trackVolume(): Float = volume

    fun setVolume(value: Float){
        volume = value.coerceIn(0f, 1f)
        current?.setVolume(volume)
    }

    /** Seeks within the current track, clamped to its length. */
    fun seekTo(seconds: Float){
        val music = current ?: return
        val length = music.length
        music.setPosition(seconds.coerceIn(0f, if(length > 0f) length else seconds.coerceAtLeast(0f)))
    }

    fun lyricsOfCurrent(): List<LyricLine> = lyrics

    /** @return the line that is playing at [time], or null when the track has no timed lyrics. */
    fun lyricAt(time: Float): String?{
        val timed = lyrics.filter { it.time >= 0f }
        if(timed.isEmpty()) return null

        var result: String? = null
        for(line in timed){
            if(line.time <= time) result = line.text else break
        }
        return result
    }

    /** @return the plain lyrics of the current track, for files without timestamps. */
    fun plainLyrics(): List<String> = lyrics.filter { it.time < 0f }.map { it.text }

    //region playback

    /** Loads every supported file in the music folder. */
    fun refreshPlaylist(): ArrayList<Fi>{
        val folder = musicFolder()
        val found = ArrayList<Fi>()

        for(file in folder.list()){
            if(file.isDirectory) continue
            if(file.extension().lowercase() in extensions) found.add(file)
        }

        found.sortBy { it.nameWithoutExtension().lowercase() }
        playlist = found

        if(playlistIndex >= playlist.size) playlistIndex = -1
        return playlist
    }

    fun playlistFiles(): ArrayList<Fi> = playlist

    fun playFile(file: Fi){
        stop()

        val music = try{
            Core.audio.newMusic(file)
        }catch(e: Throwable){
            Log.err("Failed to load local music: $file", e)
            return
        }

        if(!music.valid()){
            Log.warn("Unsupported audio file: @", file)
            return
        }

        music.setVolume(volume)
        music.setLooping(false)
        music.play()

        current = music
        currentFile = file
        playlistIndex = playlist.indexOfFirst { it.absolutePath() == file.absolutePath() }

        lyrics = Lyrics.read(file)
        startLyricTimer()
    }

    fun play(){
        val music = current
        if(music != null){
            music.play()
            startLyricTimer()
            return
        }

        //nothing loaded yet: start with the first track of the folder
        if(playlist.isEmpty()) refreshPlaylist()
        if(playlist.isNotEmpty()) playFile(playlist.first())
    }

    fun pause(){
        current?.pause(true)
        stopLyricTimer()
    }

    fun togglePause(){
        val music = current ?: return play()
        if(music.isPlaying()) pause() else play()
    }

    fun stop(){
        current?.stop()
        current?.dispose()
        current = null
        currentFile = null
        lyrics = emptyList()
        stopLyricTimer()
    }

    /** Skips forward by one track, wrapping around. */
    fun next(){
        if(playlist.isEmpty()) refreshPlaylist()
        if(playlist.isEmpty()) return

        val index = when{
            playlistIndex < 0 -> 0
            shuffle -> (Math.random() * playlist.size).toInt().coerceIn(0, playlist.size - 1)
            else -> (playlistIndex + 1) % playlist.size
        }

        playFile(playlist[index])
    }

    fun previous(){
        if(playlist.isEmpty()) refreshPlaylist()
        if(playlist.isEmpty()) return

        val index = if(playlistIndex <= 0) playlist.size - 1 else playlistIndex - 1
        playFile(playlist[index])
    }

    fun setShuffle(value: Boolean){
        shuffle = value
    }

    fun isShuffle(): Boolean = shuffle

    fun setRepeat(value: Boolean){
        repeat = value
    }

    fun isRepeat(): Boolean = repeat

    /** Called every frame while a track is loaded, to advance the playlist and lyrics. */
    fun update(){
        val music = current ?: return

        //keep the game's own music out of the way while a local track is playing
        if(Vars.control.sound.isPlaying()) Vars.control.sound.stop()

        if(!music.isPlaying() && music.length > 0f && music.position >= music.length - 0.05f){
            if(repeat && playlist.size <= 1){
                music.setPosition(0f)
                music.play()
            }else{
                next()
            }
        }
    }

    //endregion

    //region lyrics timer

    private fun startLyricTimer(){
        if(lyricTimer != null) return

        //the lyric label is refreshed by the UI itself; this timer only guards against a track
        //ending while the window is closed
        lyricTimer = Timer.schedule(Runnable { update() }, 0f, 1f)
    }

    private fun stopLyricTimer(){
        lyricTimer?.cancel()
        lyricTimer = null
    }

    //endregion

    /**
     * Reads lyrics from audio files.
     *
     * The parsing is deliberately small: it only looks for the tags that actually store lyrics,
     * and it never fails on a malformed file (the result is simply "no lyrics").
     */
    object Lyrics{

        fun read(file: Fi): List<LyricLine>{
            return try{
                val bytes = file.readBytes()
                if(bytes.isEmpty()) return emptyList()

                val fromTag = fromId3(bytes) ?: fromVorbis(file)
                fromTag ?: fromLrcFile(file) ?: emptyList()
            }catch(e: Throwable){
                Log.err("Failed to read lyrics from $file", e)
                emptyList()
            }
        }

        /** @return the raw lyric text stored in an ID3v2 tag, or null. */
        private fun fromId3(bytes: ByteArray): List<LyricLine>?{
            if(bytes.size < 10) return null
            if(bytes[0] != 'I'.code.toByte() || bytes[1] != 'D'.code.toByte() || bytes[2] != '3'.code.toByte()) return null

            val major = bytes[3].toInt()
            val flags = bytes[5].toInt()
            val size = syncSafe(bytes, 6)

            var offset = 10
            if((flags and 0x40) != 0 && bytes.size > offset + 4) offset += 4 + readInt(bytes, offset)

            val end = (offset + size).coerceAtMost(bytes.size)
            var pos = offset

            while(pos + 10 <= end){
                val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
                if(!id.all { it.isLetterOrDigit() }) break

                val frameSize = if(major >= 4) syncSafe(bytes, pos + 4) else readInt(bytes, pos + 4)
                if(frameSize <= 0 || pos + 10 + frameSize > end) break

                if(id == "USLT"){
                    val text = decodeLyricFrame(bytes, pos + 10, frameSize, encoding(bytes, pos + 10))
                    if(text.isNotBlank()) return parse(text)
                }else if(id == "SYLT"){
                    val text = decodeLyricFrame(bytes, pos + 10, frameSize, encoding(bytes, pos + 10))
                    if(text.isNotBlank()) return parse(text)
                }

                pos += 10 + frameSize
            }

            return null
        }

        private fun encoding(bytes: ByteArray, at: Int): Int = bytes[at].toInt() and 0x03

        /**
         * Skips the encoding byte, language and content descriptor of a lyric frame, then decodes
         * the text. Both USLT and SYLT start with the same three fields.
         */
        private fun decodeLyricFrame(bytes: ByteArray, start: Int, size: Int, encoding: Int): String{
            if(size < 5) return ""

            //encoding(1) + language(3) + descriptor (null terminated)
            var pos = start + 4
            val end = start + size

            if(encoding == 1 || encoding == 2){
                //UTF-16 descriptors are terminated by two zero bytes
                while(pos + 1 < end && !(bytes[pos] == 0.toByte() && bytes[pos + 1] == 0.toByte())) pos += 2
                pos += 2
            }else{
                while(pos < end && bytes[pos] != 0.toByte()) pos++
                pos++
            }

            if(pos >= end) return ""

            val charset = when(encoding){
                1, 2 -> Charsets.UTF_16
                3 -> Charsets.UTF_8
                else -> Charsets.ISO_8859_1
            }

            val raw = String(bytes, pos, end - pos, charset)
            //SYLT stores timestamp/text pairs with embedded separators; keep the readable text
            return raw.replace("\u0000", "\n").trim()
        }

        /** @return lyrics from a Vorbis comment block (OGG/FLAC), or null. */
        private fun fromVorbis(file: Fi): List<LyricLine>?{
            val bytes = file.readBytes()
            val marker = "LYRICS=".toByteArray(Charsets.ISO_8859_1)
            val alt = "UNSYNCEDLYRICS=".toByteArray(Charsets.ISO_8859_1)

            for(target in arrayOf(marker, alt)){
                val index = indexOf(bytes, target)
                if(index < 0) continue

                //the comment runs until the next NUL or the end of the block
                var end = index + target.size
                while(end < bytes.size && bytes[end] != 0.toByte()) end++

                if(end <= index + target.size) continue
                val text = String(bytes, index + target.size, end - index - target.size, Charsets.UTF_8)
                if(text.isNotBlank()) return parse(text)
            }

            return null
        }

        /** @return lyrics from a file named like the track with an `.lrc` or `.txt` extension. */
        private fun fromLrcFile(file: Fi): List<LyricLine>?{
            for(extension in arrayOf("lrc", "txt")){
                val sidecar = file.parent().child(file.nameWithoutExtension() + "." + extension)
                if(!sidecar.exists()) continue

                try{
                    val text = sidecar.readString()
                    if(text.isNotBlank()) return parse(text)
                }catch(e: Throwable){
                    Log.err("Failed to read $sidecar", e)
                }
            }

            return null
        }

        /** Parses LRC timestamps and plain text into lines. */
        fun parse(text: String): List<LyricLine>{
            val lines = ArrayList<LyricLine>()
            val stamp = Regex("""\[(\d{1,2}):(\d{1,2})(?:[.:](\d{1,3}))?]""")

            for(raw in text.replace("\r\n", "\n").split('\n')){
                val line = raw.trim()
                if(line.isEmpty()) continue

                val matches = stamp.findAll(line).toList()
                if(matches.isEmpty()){
                    //no timestamp: treat as plain text, unless it is an ID3/LRC metadata tag
                    if(!line.startsWith("[") && !line.startsWith("{")) lines.add(LyricLine(-1f, line))
                    continue
                }

                val body = line.substring(matches.last().range.last + 1).trim()
                if(body.isEmpty()) continue

                for(match in matches){
                    val minutes = match.groupValues[1].toIntOrNull() ?: continue
                    val seconds = match.groupValues[2].toIntOrNull() ?: continue
                    val fraction = match.groupValues[3]

                    val extra = when(fraction.length){
                        0 -> 0f
                        1 -> fraction.toInt() / 10f
                        2 -> fraction.toInt() / 100f
                        else -> fraction.toInt() / 1000f
                    }

                    lines.add(LyricLine(minutes * 60f + seconds + extra, body))
                }
            }

            lines.sortBy { if(it.time < 0f) Float.MAX_VALUE else it.time }
            return lines
        }

        private fun syncSafe(bytes: ByteArray, at: Int): Int{
            return ((bytes[at].toInt() and 0x7F) shl 21) or
                ((bytes[at + 1].toInt() and 0x7F) shl 14) or
                ((bytes[at + 2].toInt() and 0x7F) shl 7) or
                (bytes[at + 3].toInt() and 0x7F)
        }

        private fun readInt(bytes: ByteArray, at: Int): Int{
            return ((bytes[at].toInt() and 0xFF) shl 24) or
                ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or
                (bytes[at + 3].toInt() and 0xFF)
        }

        private fun indexOf(haystack: ByteArray, needle: ByteArray): Int{
            outer@ for(i in 0..haystack.size - needle.size){
                for(j in needle.indices){
                    if(haystack[i + j] != needle[j]) continue@outer
                }
                return i
            }
            return -1
        }
    }
}
