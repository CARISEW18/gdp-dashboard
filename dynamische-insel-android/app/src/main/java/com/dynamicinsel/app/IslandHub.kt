package com.dynamicinsel.app

/**
 * Verbindet die Dienste innerhalb des App-Prozesses:
 * NotifListener (liefert Daten) → IslandHub → IslandView (zeigt an).
 * Alle Aufrufe passieren auf dem Main-Thread.
 */
object IslandHub {

    interface Listener {
        fun onMediaChanged(media: MediaInfo?)
        fun onLivesChanged(lives: List<LiveInfo>)
        fun onNotice(notice: NoticeInfo)
        fun onNoticeRemoved(key: String)
        fun onTransient(content: Content)
    }

    var listener: Listener? = null
        set(value) {
            field = value
            value?.onMediaChanged(media)
            value?.onLivesChanged(lives.values.toList())
        }

    /** true, solange die Bedienungshilfe (Overlay) läuft. */
    var islandRunning = false

    /** Messwerte zur Positionierung (werden in den Einstellungen angezeigt). */
    var diagnostics: String = ""

    /** true, solange der Benachrichtigungszugriff verbunden ist. */
    var listenerConnected = false

    var media: MediaInfo? = null
        private set

    private val lives = LinkedHashMap<String, LiveInfo>()

    fun setMedia(m: MediaInfo?) {
        media = m
        listener?.onMediaChanged(m)
    }

    fun putLive(l: LiveInfo) {
        lives[l.key] = l
        listener?.onLivesChanged(lives.values.toList())
    }

    fun removeLive(key: String) {
        if (lives.remove(key) != null) listener?.onLivesChanged(lives.values.toList())
    }

    fun clearLives(keepTests: Boolean = true) {
        val it = lives.keys.iterator()
        while (it.hasNext()) if (!(keepTests && it.next().startsWith("test:"))) it.remove()
        listener?.onLivesChanged(lives.values.toList())
    }

    fun postNotice(n: NoticeInfo) {
        listener?.onNotice(n)
    }

    fun removeNotice(key: String) {
        listener?.onNoticeRemoved(key)
    }

    fun postTransient(c: Content) {
        listener?.onTransient(c)
    }
}
