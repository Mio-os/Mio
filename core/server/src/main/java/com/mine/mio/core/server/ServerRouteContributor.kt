package com.mine.mio.core.server

import io.ktor.server.routing.Route

fun interface ServerRouteContributor {
    fun Route.install()
}
