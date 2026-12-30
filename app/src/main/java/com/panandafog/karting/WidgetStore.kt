package com.panandafog.karting

import android.content.Context
import androidx.core.content.edit
import java.util.UUID

/** Main-thread store. A request may only publish into the login generation that started it. */
internal class WidgetStore(private val context: Context) {
    private val prefs = context.getSharedPreferences("clubWidget", Context.MODE_PRIVATE)

    init {
        // The pre-configuration snapshot has no owner. Never restore it into a new account.
        if (prefs.contains("snapshot")) prefs.edit { remove("snapshot"); remove("appearance") }
    }

    val selected: Club get() {
        val key = context.getSharedPreferences("navigation", Context.MODE_PRIVATE).getString("club", null)
        return Club.entries.firstOrNull { it.key == key } ?: Club.PREMIUM
    }

    fun options(id: Int, kind: WidgetKind) = WidgetOptions.decode(prefs.getString("options/$id", null), kind, selected)

    fun instance(id: Int, kind: WidgetKind): WidgetInstance {
        val settings = options(id, kind)
        return WidgetInstance(id, kind, settings, settings.club ?: selected)
    }

    fun all() = WidgetKind.instances(context).map { (id, kind) -> instance(id, kind) }

    fun configure(id: Int, options: WidgetOptions) {
        prefs.edit { putString("options/$id", options.encode()) }
    }

    fun delete(id: Int) = prefs.edit { remove("options/$id") }

    fun restore(oldIds: IntArray, ids: IntArray) {
        val saved = oldIds.map { prefs.getString("options/$it", null) }
        prefs.edit {
            oldIds.forEach { remove("options/$it") }
            ids.forEachIndexed { index, id -> saved.getOrNull(index)?.let { putString("options/$id", it) } }
        }
    }

    fun generation(club: Club): String {
        val key = "generation/${club.key}"
        return prefs.getString(key, null) ?: UUID.randomUUID().toString().also { prefs.edit { putString(key, it) } }
    }

    fun clear(club: Club) {
        volatile.keys.removeAll { it.club == club }
        prefs.edit {
            putString("generation/${club.key}", UUID.randomUUID().toString())
            prefs.all.keys.filter { it.startsWith("result/${club.key}/") }.forEach { remove(it) }
        }
    }

    fun read(query: WidgetQuery): WidgetResult? = volatile[query] ?:
        WidgetResult.decode(prefs.getString("result/${query.key}", null), query.club)

    fun publish(query: WidgetQuery, owner: String, data: WidgetResult, persist: Boolean): Boolean {
        if (data.stats.club != query.club || generation(query.club) != owner) return false
        val key = "result/${query.key}"
        if (persist) {
            volatile.remove(query)
            val value = data.encode()
            if (prefs.getString(key, null) != value) prefs.edit { putString(key, value) }
        } else {
            prefs.edit { remove(key) }
            volatile[query] = data
        }
        return true
    }

    companion object {
        // The user explicitly chose not to remember these logins.
        private val volatile = mutableMapOf<WidgetQuery, WidgetResult>()

        fun endTemporarySessions(context: Context) {
            for (club in volatile.keys.map { it.club }.distinct()) invalidate(context, club)
        }

        fun invalidate(context: Context, club: Club) {
            val store = WidgetStore(context)
            store.clear(club)
            WidgetUpdates.redraw(context, club)
        }
    }
}
