package main

import arc.Core
import arc.audio.Music
import arc.files.Fi
import arc.util.Log
import arc.util.Timer
import java.io.ByteArrayOutputStream
import mindustry.Vars

/**
 * Plays local audio files without copying them anywhere.
 *
 * Tracks come from two places: every supported file in the `music` folder inside the game's data
 * directory, and any file the player picks with the add button. Picked files are remembered by
 * their absolute path and opened only when playback starts; the audio engine streams them from
 * that path (it may keep a temporary decode cache of its own, but the original file is never
 * moved or duplicated into the music folder).
 *
 * Lyrics are read from the same file at playback time: ID3v2 `USLT`/`SYLT` frames, Vorbis
 * `LYRICS`/`UNSYNCEDLYRICS` comments, or a `.lrc` file next to the track. A track without any
 * lyrics still plays normally; the player simply shows that no lyrics were found.
 */
object SectorProductionMusic{

    /** Folder inside the data directory that is scanned for tracks. */
    const val folderName = "music"

    /** Extensions the player lists; unsupported containers are kept visible so they can be explained. */
    val extensions = arrayOf("ogg", "mp3", "wav", "flac")

    /**
     * Containers the engine has no decoder for.
     *
     * Mindustry's native audio library only ships dr_wav, dr_mp3 and stb_vorbis, so M4A/AAC, WMA
     * and Opus cannot be decoded. FLAC is handled by the bundled [FlacDecoder] instead.
     */
    val unsupportedFormats = setOf("m4a", "aac", "wma", "opus", "aiff")

    /** Files larger than this are not decoded through the memory fallback. */
    private const val maxMemoryDecode = 96L * 1024 * 1024

    /** Absolute paths of tracks the player added by hand, newline separated. */
    private const val addedKey = "sectorprod-music-added"

    /** Display names of cache copies, `path\u0001name` per line. */
    private const val titlesKey = "sectorprod-music-titles"

    /** How much of a file is scanned for Vorbis comments. */
    private const val vorbisScanBytes = 1024 * 1024

    private var current: Music? = null
    private var currentFile: Fi? = null
    private var volume = 0.8f
    private var playlist = ArrayList<Fi>()
    private var playlistIndex = -1
    private var shuffle = false
    private var repeat = true

    /** Parsed lyrics of the current track, empty when the file has none. */
    private var lyrics: List<LyricLine> = emptyList()
    /** Why the current track has no lyrics, for the player window. */
    private var lyricsMissing = false
    private var lyricTimer: Timer.Task? = null

    /** A single lyric line, with its time in seconds when the file provides one. */
    class LyricLine(val time: Float, val text: String)

    /** @return the folder that holds scanned tracks; it is created on first access. */
    fun musicFolder(): Fi{
        val folder = Core.settings.getDataDirectory().child(folderName)
        if(!folder.exists()) folder.mkdirs()
        return folder
    }

    fun isPlaying(): Boolean = current?.isPlaying() == true
    fun hasTrack(): Boolean = currentFile != null

    fun currentName(): String? = currentFile?.let { displayName(it) }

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

    /** @return true when the current track has no lyrics at all. */
    fun currentHasNoLyrics(): Boolean = lyricsMissing

    /** @return the line that is playing at [time], or null when the track has no timed lyrics. */
    fun lyricAt(time: Float): String?{
        if(lyrics.isEmpty()) return null

        var result: String? = null
        for(line in lyrics){
            if(line.time < 0f) continue
            if(line.time <= time) result = line.text else break
        }
        return result
    }

    //region playlist

    /**
     * Rebuilds the playlist from the music folder plus the files added by hand.
     *
     * Missing added files are dropped silently, so a playlist copied from another machine does not
     * leave dead entries behind.
     */
    fun refreshPlaylist(): ArrayList<Fi>{
        val found = ArrayList<Fi>()
        val seen = HashSet<String>()

        val folder = musicFolder()
        if(folder.exists()){
            for(file in folder.list()){
                if(file.isDirectory) continue
                if(!isAudio(file)) continue
                if(seen.add(file.absolutePath())) found.add(file)
            }
        }

        for(path in addedPaths()){
            val file = Core.files.absolute(path)
            if(!file.exists() || file.isDirectory) continue
            if(seen.add(file.absolutePath())) found.add(file)
        }

        found.sortBy { it.nameWithoutExtension().lowercase() }
        playlist = found

        //keep the pointer on the playing track, even if the list order changed
        val playing = currentFile
        playlistIndex = if(playing != null){
            playlist.indexOfFirst { it.absolutePath() == playing.absolutePath() }
        }else if(playlistIndex >= playlist.size){
            -1
        }else{
            playlistIndex
        }

        return playlist
    }

    fun playlistFiles(): ArrayList<Fi> = playlist

    /** Adds [file] to the playlist by path; the file itself is left where it is. */
    fun addTrack(file: Fi){
        if(!isAudio(file)){
            Log.warn("Not an audio file: @", file)
            return
        }

        val path = file.absolutePath()
        val existing = playlist.firstOrNull { it.absolutePath() == path }

        if(existing == null){
            playlist.add(file)
            playlist.sortBy { it.nameWithoutExtension().lowercase() }
        }

        saveAddedPaths()
        playlistIndex = playlist.indexOfFirst { it.absolutePath() == path }
    }

    /** Removes [file] from the playlist without touching the file on disk. */
    fun removeTrack(file: Fi){
        val path = file.absolutePath()
        playlist.removeAll { it.absolutePath() == path }

        val added = addedPaths()
        if(added.remove(path)) Core.settings.put(addedKey, added.joinToString("\n"))

        if(playlistIndex >= playlist.size) playlistIndex = -1
    }

    private fun isAudio(file: Fi): Boolean = file.extension().lowercase() in extensions

    private fun addedPaths(): ArrayList<String>{
        val raw = Core.settings.getString(addedKey, "")
        if(raw.isBlank()) return ArrayList()

        val result = ArrayList<String>()
        for(line in raw.split('\n')){
            val path = line.trim()
            if(path.isNotEmpty()) result.add(path)
        }
        return result
    }

    /** Stores every playlist entry that lives outside the music folder. */
    private fun saveAddedPaths(){
        val folder = musicFolder().absolutePath()
        val paths = playlist
            .map { it.absolutePath() }
            .filter { !it.startsWith(folder) }

        Core.settings.put(addedKey, paths.joinToString("\n"))
    }

    //endregion

    //region playback

    /** Titles of tracks that had to be copied into the cache (Android content files). */
    private val titles = HashMap<String, String>()
    private var titlesLoaded = false
    /** Guards against starting two FLAC decodes at once. */
    private var decodingFlac = false

    /** @return the name to show for [file]; cache copies keep their original name. */
    fun displayName(file: Fi): String{
        if(!titlesLoaded){
            titlesLoaded = true
            val raw = Core.settings.getString(titlesKey, "")
            if(raw.isNotBlank()){
                for(line in raw.split('\n')){
                    val separator = line.indexOf('\u0001')
                    if(separator <= 0) continue
                    titles[line.substring(0, separator)] = line.substring(separator + 1)
                }
            }
        }

        return titles[file.absolutePath()] ?: file.nameWithoutExtension()
    }

    private fun saveTitles(){
        Core.settings.put(titlesKey, titles.entries.joinToString("\n"){ it.key + "\u0001" + it.value })
    }

    /**
     * Makes sure [file] is a real file the audio engine can stream.
     *
     * On Android the file picker hands back a content-resolver entry that has no usable path
     * (`exists()` is false even though the data is readable). Such files are streamed into an
     * ASCII-named cache file, which is what the rest of the player uses.
     *
     * @return the real file to play, or null when it cannot be read.
     */
    fun materialize(file: Fi): Fi?{
        val exists = try{ file.exists() && !file.isDirectory && file.length() > 0 }catch(e: Throwable){ false }
        if(exists) return file

        return try{
            val target = cacheCopy(file, "sectorprod-music-", file.extension().lowercase().ifEmpty { "audio" })

            //stream instead of readBytes: picked files can be tens of megabytes
            file.read().use { input ->
                target.write(input, false)
            }

            if(target.length() <= 0){
                target.delete()
                return null
            }

            titles[target.absolutePath()] = file.nameWithoutExtension()
            saveTitles()

            target
        }catch(e: Throwable){
            Log.err("Failed to read picked audio file $file", e)
            null
        }
    }

    /** An ASCII-named cache file derived from [file]. */
    private fun cacheCopy(file: Fi, prefix: String, extension: String): Fi{
        val suffix = Integer.toHexString(file.absolutePath().hashCode())
        return Core.files.cache("$prefix$suffix.$extension")
    }

    /**
     * Opens [file] and starts playing it.
     *
     * FLAC files are converted to a temporary WAV first, because the game's audio engine only
     * ships WAV, MP3 and OGG decoders.
     */
    fun playFile(file: Fi): Boolean{
        stop()

        val real = materialize(file) ?: return false
        if(isFlacFile(real)) return playFlac(real)

        return startMusic(real)
    }

    /** Starts the engine music for an already playable file. */
    private fun startMusic(file: Fi): Boolean{
        val music = openMusic(file) ?: return false

        music.setVolume(volume)
        music.setLooping(false)
        music.play()

        current = music
        currentFile = file
        playlistIndex = playlist.indexOfFirst { it.absolutePath() == file.absolutePath() }

        //read the lyrics now; a track without them plays exactly the same
        lyrics = Lyrics.read(file)
        lyricsMissing = lyrics.isEmpty()

        startTicker()
        return true
    }

    /** @return true when [file] is a FLAC stream. */
    private fun isFlacFile(file: Fi): Boolean{
        if(file.extension().equals("flac", ignoreCase = true)) return true

        return try{
            file.read().use { input ->
                val head = ByteArray(4)
                var read = 0
                while(read < 4){
                    val n = input.read(head, read, 4 - read)
                    if(n <= 0) break
                    read += n
                }
                FlacDecoder.isFlac(head)
            }
        }catch(e: Throwable){
            false
        }
    }

    /**
     * Plays a FLAC file directly: the decoder turns it into PCM in memory, which is handed to the
     * audio engine as a WAV byte stream. No temporary file is written and nothing is converted on
     * disk.
     *
     * The decode runs on a background thread; a loading indicator covers the short wait.
     */
    private fun playFlac(file: Fi): Boolean{
        if(decodingFlac) return false
        decodingFlac = true

        Core.app.post {
            Vars.ui.loadfrag.show(Core.bundle.get("sectorprod.music.decoding", "Decoding FLAC..."))
        }

        Thread(Runnable {
            var wav: ByteArray? = null

            try{
                val bytes = file.readBytes()
                wav = FlacDecoder.decodeToArray(bytes)
            }catch(e: Throwable){
                Log.err("Failed to decode FLAC $file", e)
            }

            val result = wav
            Core.app.post {
                Vars.ui.loadfrag.hide()
                decodingFlac = false

                if(result == null || !startMusicFromBytes(file, result)){
                    Vars.ui.showErrorMessage(Core.bundle.get("sectorprod.music.flacFailed",
                        "Could not decode this FLAC file."))
                }
            }
        }, "sectorprod-flac-decode").start()

        return true
    }

    /** Starts playback from an in-memory WAV stream, keeping [file] as the track identity. */
    private fun startMusicFromBytes(file: Fi, wav: ByteArray): Boolean{
        val music = Music()

        try{
            music.load(wav)
        }catch(e: Throwable){
            Log.err("Failed to load decoded FLAC $file", e)
            music.dispose()
            return false
        }

        if(!music.valid()){
            music.dispose()
            return false
        }

        music.setVolume(volume)
        music.setLooping(false)
        music.play()

        current = music
        currentFile = file
        playlistIndex = playlist.indexOfFirst { it.absolutePath() == file.absolutePath() }

        lyrics = Lyrics.read(file)
        lyricsMissing = lyrics.isEmpty()

        startTicker()
        return true
    }

    /** @return a playable music instance for [file], or null when it cannot be decoded. */
    private fun openMusic(file: Fi): Music?{
        if(isUnsupportedFormat(file)){
            Log.warn("Audio format is not supported by the game engine: @", file)
            return null
        }

        val path = file.absolutePath()
        //the engine copies a file into a temporary path derived from its own name before opening
        //it natively; names with spaces plus non-ASCII characters are not reliably openable that
        //way on Windows, so those files go through an ASCII-safe temporary copy instead
        val nonAsciiPath = path.any { it.code > 127 }

        if(!nonAsciiPath){
            engineMusic(file)?.let { return it }
        }else{
            tempCopy(file)?.let { copy ->
                try{
                    engineMusic(copy)?.let { return it }
                }finally{
                    copy.delete()
                }
            }
        }

        //last resort: decode straight from memory, which needs no file path at all
        memoryMusic(file)?.let { return it }

        return if(nonAsciiPath) engineMusic(file) else null
    }

    /**
     * Copies [file] to a cache file whose name is pure ASCII, keeping its extension so the
     * decoder still recognises the container.
     */
    private fun tempCopy(file: Fi): Fi?{
        return try{
            val extension = file.extension().lowercase().ifEmpty { "audio" }
            val suffix = Integer.toHexString(file.absolutePath().hashCode())
            val temp = Core.files.cache("sectorprod-music-$suffix.$extension")

            file.copyTo(temp)
            temp
        }catch(e: Throwable){
            Log.err("Failed to prepare a temporary copy of $file", e)
            null
        }
    }

    /** Tries the engine's streaming loader, which handles its own temporary file. */
    private fun engineMusic(file: Fi): Music?{
        return try{
            val music = Core.audio.newMusic(file)
            if(music.valid()){
                music
            }else{
                music.dispose()
                null
            }
        }catch(e: Throwable){
            Log.err("Failed to load local music: $file", e)
            null
        }
    }

    /** Decodes the file bytes directly, avoiding any temporary path. */
    private fun memoryMusic(file: Fi): Music?{
        val length = try{ file.length() }catch(e: Throwable){ 0L }
        if(length <= 0L || length > maxMemoryDecode) return null

        return try{
            val bytes = file.readBytes()
            val music = Music()
            music.load(bytes)

            if(music.valid()){
                music
            }else{
                music.dispose()
                null
            }
        }catch(e: Throwable){
            Log.err("Failed to decode local music: $file", e)
            null
        }
    }

    /** @return true when the file's container is known not to be decodable by the game engine. */
    fun isUnsupportedFormat(file: Fi): Boolean = file.extension().lowercase() in unsupportedFormats

    fun play(){
        val music = current
        if(music != null){
            music.play()
            startTicker()
            return
        }

        if(playlist.isEmpty()) refreshPlaylist()
        if(playlist.isNotEmpty()) playFile(playlist.first())
    }

    fun pause(){
        current?.pause(true)
        stopTicker()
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
        lyricsMissing = false
        stopTicker()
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

    /** Advances the playlist when a track ends and keeps the game's music silent. */
    fun update(){
        val music = current ?: return

        //keep the game's own music out of the way while a local track is playing
        if(Vars.control.sound.isPlaying()) Vars.control.sound.stop()

        val length = music.length
        if(!music.isPlaying() && length > 0f && music.position >= length - 0.05f){
            if(repeat && playlist.size <= 1){
                music.setPosition(0f)
                music.play()
            }else{
                next()
            }
        }
    }

    //endregion

    //region ticker

    private fun startTicker(){
        if(lyricTimer != null) return

        //advances the playlist when a track ends, even while the player window is closed
        lyricTimer = Timer.schedule(Runnable { update() }, 0f, 0.5f)
    }

    private fun stopTicker(){
        lyricTimer?.cancel()
        lyricTimer = null
    }

    //endregion

    /**
     * Reads lyrics from audio files.
     *
     * Only the tags that actually store lyrics are looked at, and any problem simply means "no
     * lyrics": the track still plays.
     */
    object Lyrics{

        fun read(file: Fi): List<LyricLine>{
            //sidecar first: an .lrc next to the track is explicit and cheap to read
            fromSidecar(file)?.let { return it }

            return try{
                fromId3(file) ?: fromVorbis(file) ?: emptyList()
            }catch(e: Throwable){
                Log.err("Failed to read lyrics from $file", e)
                emptyList()
            }
        }

        /** @return the ID3v2 lyrics, or null when the file has none. */
        private fun fromId3(file: Fi): List<LyricLine>?{
            val header = readPrefix(file, 10)
            if(header.size < 10) return null
            if(header[0] != 'I'.code.toByte() || header[1] != 'D'.code.toByte() || header[2] != '3'.code.toByte()) return null

            val major = header[3].toInt()
            val flags = header[5].toInt()
            val tagSize = syncSafe(header, 6)

            //read the tag only, not the audio data that follows it
            val bytes = readPrefix(file, 10 + tagSize)
            if(bytes.size < 10) return null

            var pos = 10
            if((flags and 0x40) != 0 && bytes.size > pos + 4) pos += 4 + readInt(bytes, pos)

            val end = (10 + tagSize).coerceAtMost(bytes.size)

            while(pos + 10 <= end){
                val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
                if(!id.all { it.isLetterOrDigit() }) break

                val frameSize = if(major >= 4) syncSafe(bytes, pos + 4) else readInt(bytes, pos + 4)
                if(frameSize <= 0 || pos + 10 + frameSize > end) break

                if(id == "USLT" || id == "SYLT"){
                    val text = decodeLyricFrame(bytes, pos + 10, frameSize, encoding(bytes, pos + 10))
                    if(text.isNotBlank()){
                        val parsed = parse(text)
                        if(parsed.isNotEmpty()) return parsed
                    }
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
            val bytes = readPrefix(file, vorbisScanBytes)
            if(bytes.isEmpty()) return null

            val markers = arrayOf(
                "LYRICS=".toByteArray(Charsets.ISO_8859_1),
                "UNSYNCEDLYRICS=".toByteArray(Charsets.ISO_8859_1)
            )

            for(target in markers){
                val index = indexOf(bytes, target)
                if(index < 0) continue

                //the comment runs until the next NUL or the end of the scanned block
                var end = index + target.size
                while(end < bytes.size && bytes[end] != 0.toByte()) end++

                if(end <= index + target.size) continue

                val text = String(bytes, index + target.size, end - index - target.size, Charsets.UTF_8)
                if(text.isNotBlank()){
                    val parsed = parse(text)
                    if(parsed.isNotEmpty()) return parsed
                }
            }

            return null
        }

        /** @return lyrics from a file named like the track with an `.lrc` or `.txt` extension. */
        private fun fromSidecar(file: Fi): List<LyricLine>?{
            val parent = try{
                file.parent()
            }catch(e: Throwable){
                null
            }

            if(parent == null) return null

            for(extension in arrayOf("lrc", "txt")){
                val sidecar = try{
                    parent.child(file.nameWithoutExtension() + "." + extension)
                }catch(e: Throwable){
                    continue
                }

                if(!sidecar.exists()) continue

                try{
                    val text = sidecar.readString()
                    if(text.isNotBlank()){
                        val parsed = parse(text)
                        if(parsed.isNotEmpty()) return parsed
                    }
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
                    //no timestamp: plain text, unless it is an LRC metadata tag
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

        /** Reads at most [maxBytes] from the start of [file]; a failure returns no bytes. */
        private fun readPrefix(file: Fi, maxBytes: Int): ByteArray{
            if(maxBytes <= 0) return ByteArray(0)

            return try{
                file.read().use { input ->
                    val out = ByteArrayOutputStream(minOf(maxBytes, 64 * 1024))
                    val buffer = ByteArray(16 * 1024)
                    var total = 0

                    while(total < maxBytes){
                        val read = input.read(buffer, 0, minOf(buffer.size, maxBytes - total))
                        if(read <= 0) break
                        out.write(buffer, 0, read)
                        total += read
                    }

                    out.toByteArray()
                }
            }catch(e: Throwable){
                Log.err("Failed to read $file", e)
                ByteArray(0)
            }
        }

        private fun syncSafe(bytes: ByteArray, at: Int): Int{
            if(at + 3 >= bytes.size) return 0
            return ((bytes[at].toInt() and 0x7F) shl 21) or
                ((bytes[at + 1].toInt() and 0x7F) shl 14) or
                ((bytes[at + 2].toInt() and 0x7F) shl 7) or
                (bytes[at + 3].toInt() and 0x7F)
        }

        private fun readInt(bytes: ByteArray, at: Int): Int{
            if(at + 3 >= bytes.size) return 0
            return ((bytes[at].toInt() and 0xFF) shl 24) or
                ((bytes[at + 1].toInt() and 0xFF) shl 16) or
                ((bytes[at + 2].toInt() and 0xFF) shl 8) or
                (bytes[at + 3].toInt() and 0xFF)
        }

        private fun indexOf(haystack: ByteArray, needle: ByteArray): Int{
            if(needle.isEmpty() || haystack.size < needle.size) return -1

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
