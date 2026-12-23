package com.panandafog.karting

import androidx.compose.foundation.layout.*
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier

// A manual refresh can start several requests while cached content remains visible.
// The page owns the initial slot. Its child loaders join the same cycle as they start.
internal class PageRefresh(val revision: Int) {
    private var pending by mutableIntStateOf(1)
    val running get() = pending > 0

    suspend fun <T> track(load: suspend () -> T): T {
        if (!running) return load()
        pending++
        return try { load() } finally { pending-- }
    }

    suspend fun runPage(load: suspend () -> Unit) {
        try { load() } finally { pending-- }
    }
}

internal val LocalPageRefresh = compositionLocalOf<PageRefresh?> { null }

internal suspend fun <T> PageRefresh?.duringRefresh(load: suspend () -> T): T =
    if (this == null) load() else track(load)

@Composable
internal fun RefreshablePage(
    enabled: Boolean, reload: suspend () -> Unit, content: @Composable ColumnScope.(Int) -> Unit
) {
    var request by remember { mutableStateOf<PageRefresh?>(null) }
    val current = request
    val revision = current?.revision ?: 0
    PullToRefreshBox(
        enabled = enabled, isRefreshing = current?.running == true,
        onRefresh = { if (current?.running != true) request = PageRefresh(revision + 1) },
        modifier = Modifier.fillMaxSize()
    ) {
        CompositionLocalProvider(LocalPageRefresh provides current) {
            Column(Modifier.fillMaxSize()) { content(revision) }
        }
    }
    LaunchedEffect(current) { current?.runPage(reload) }
}
