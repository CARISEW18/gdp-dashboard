package com.eljefe.mini

import android.content.Context

class Prefs(context: Context) {
    private val sp = context.getSharedPreferences("el_jefe", Context.MODE_PRIVATE)

    var code: String
        get() = sp.getString("code", DEFAULT_CODE)!!.ifBlank { DEFAULT_CODE }
        set(v) = sp.edit().putString("code", v.trim()).apply()

    var maxPages: Int
        get() = sp.getInt("max_pages", 8)
        set(v) = sp.edit().putInt("max_pages", v).apply()

    var speak: Boolean
        get() = sp.getBoolean("speak", true)
        set(v) = sp.edit().putBoolean("speak", v).apply()

    var useAi: Boolean
        get() = sp.getBoolean("use_ai", true)
        set(v) = sp.edit().putBoolean("use_ai", v).apply()

    var downloadId: Long
        get() = sp.getLong("download_id", -1)
        set(v) = sp.edit().putLong("download_id", v).apply()

    var modelName: String
        get() = sp.getString("model_name", "")!!
        set(v) = sp.edit().putString("model_name", v).apply()

    var pendingRepo: String
        get() = sp.getString("pending_repo", "")!!
        set(v) = sp.edit().putString("pending_repo", v).apply()

    var pendingFile: String
        get() = sp.getString("pending_file", "")!!
        set(v) = sp.edit().putString("pending_file", v).apply()

    var pendingSize: Long
        get() = sp.getLong("pending_size", 0)
        set(v) = sp.edit().putLong("pending_size", v).apply()

    companion object {
        const val DEFAULT_CODE = "El Jefe"
    }
}
