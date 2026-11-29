package net.sbo.mod.utils.http

import net.sbo.mod.utils.events.Register
import java.net.http.HttpClient

internal fun createRefreshingHttpClient(
    refreshIntervalTicks: Int? = RefreshingHttpClient.DEFAULT_REFRESH_INTERVAL_TICKS,
    configure: HttpClient.Builder.() -> Unit
): RefreshingHttpClient = RefreshingHttpClient(
    refreshIntervalTicks = refreshIntervalTicks,
    scheduleRefresh = { interval, refresh -> Register.onTick(interval) { refresh() } },
    configure = configure
)
