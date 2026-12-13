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
        fun onOpenQuick() {}
        /** Alle Benachrichtigungen der Leiste, neueste zuerst. */
        fun onNotificationsChanged(list: List<NoticeInfo>) {}
    }

    var listener: Listener? = null
        set(value) {
            field = value
            value?.onMediaChanged(media)
            value?.onLivesChanged(lives.values.toList())
            value?.onNotificationsChanged(notifications())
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

    /** Apps, die gerade etwas in der Insel zeigen. */
    fun livePackages(): Set<String> =
        lives.values.map { it.pkg }.toSet() + listOfNotNull(media?.pkg) + stacked.values.map { it.pkg }

    // ---------------------------------------------------------------- Benachrichtigungs-Stapel

    private val stacked = LinkedHashMap<String, NoticeInfo>()

    fun notifications(): List<NoticeInfo> = stacked.values.sortedByDescending { it.postTime }

    fun putNotification(n: NoticeInfo) {
        stacked[n.key] = n
        listener?.onNotificationsChanged(notifications())
    }

    fun removeNotification(key: String) {
        if (stacked.remove(key) != null) listener?.onNotificationsChanged(notifications())
    }

    fun clearNotifications() {
        if (stacked.isEmpty()) return
        stacked.clear()
        listener?.onNotificationsChanged(emptyList())
    }

    fun removeLive(key: String) {
        if (lives.remove(key) != null) listener?.onLivesChanged(lives.values.toList())
    }

    fun clearLives(keepTests: Boolean = true) {
        val it = lives.keys.iterator()
        while (it.hasNext()) {
            val k = it.next()
            // Eigene Aktivitäten (Test, Sprachaufnahme) kommen nicht aus Benachrichtigungen.
            if (!(keepTests && k.startsWith("test:")) && !k.startsWith("rec:")) it.remove()
        }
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

    fun openQuick() {
        listener?.onOpenQuick()
    }

    // ---------------------------------------------------------------- Pegel der Sprachaufnahme

    /** Ringpuffer der letzten Lautstärke-Werte (0…1) für die Wellenform. */
    val recLevels = FloatArray(64)
    var recLevelPos = 0
        private set

    fun pushLevel(v: Float) {
        recLevels[recLevelPos % recLevels.size] = v.coerceIn(0f, 1f)
        recLevelPos++
    }

    /** i = 0 → neuester Wert. */
    fun level(i: Int): Float {
        if (i >= recLevelPos || i >= recLevels.size) return 0f
        return recLevels[(recLevelPos - 1 - i).mod(recLevels.size)]
    }

    fun clearLevels() {
        recLevels.fill(0f)
        recLevelPos = 0
    }
}
