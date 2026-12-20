package io.github.reyvanza.pocketslicer.ui

enum class Destination { PREPARE, SLICE, PRINT }

enum class Route(val destination: Destination? = null) {
    PREPARE(Destination.PREPARE),
    SLICE(Destination.SLICE),
    PRINT(Destination.PRINT),
    PROFILES,
    PRESET_EDIT,
    ADVANCED,
    ABOUT,
    PRINTER,
    LOG;

    val isDestination: Boolean get() = destination != null

    companion object {
        fun of(destination: Destination): Route = when (destination) {
            Destination.PREPARE -> PREPARE
            Destination.SLICE -> SLICE
            Destination.PRINT -> PRINT
        }
    }
}

class BackStack private constructor(val routes: List<Route>) {

    init {
        require(routes.isNotEmpty() && routes.first() == Route.PREPARE) { "Prepare is the start of the back stack" }
    }

    val current: Route get() = routes.last()

    val destination: Destination get() = routes.last { it.isDestination }.destination!!

    val canGoBack: Boolean get() = routes.size > 1

    fun goTo(destination: Destination): BackStack = when {
        current == Route.of(destination) -> this
        destination == Destination.PREPARE -> START
        else -> BackStack(listOf(Route.PREPARE, Route.of(destination)))
    }

    fun open(route: Route): BackStack = when {
        route.isDestination -> goTo(route.destination!!)
        current == route -> this
        else -> BackStack(routes + route)
    }

    fun back(): BackStack? = if (canGoBack) BackStack(routes.dropLast(1)) else null

    fun encode(): String = routes.joinToString(",") { it.name }

    override fun equals(other: Any?) = other is BackStack && other.routes == routes
    override fun hashCode() = routes.hashCode()
    override fun toString() = "BackStack(${encode()})"

    companion object {
        val START = BackStack(listOf(Route.PREPARE))

        fun decode(text: String?): BackStack {
            val routes = text.orEmpty().split(',').map { name -> Route.entries.firstOrNull { it.name == name } ?: return START }
            if (routes.isEmpty() || routes.first() != Route.PREPARE || routes.size > MAX_DEPTH) return START
            return BackStack(routes)
        }

        private const val MAX_DEPTH = 8
    }
}
