package io.github.reyvanza.pocketslicer.ui

/** The three bottom-bar destinations. */
enum class Destination { PREPARE, SLICE, PRINT }

/** Everything the app can show: the three destinations, and screens opened on top of them. */
enum class Route(val destination: Destination? = null) {
    PREPARE(Destination.PREPARE),
    SLICE(Destination.SLICE),
    PRINT(Destination.PRINT),
    PROFILES,
    ADVANCED,
    ABOUT,
    PRINTER,
    LOG;

    /** True for the screens that show the bottom bar. */
    val isDestination: Boolean get() = destination != null

    companion object {
        fun of(destination: Destination): Route = when (destination) {
            Destination.PREPARE -> PREPARE
            Destination.SLICE -> SLICE
            Destination.PRINT -> PRINT
        }
    }
}

/**
 * The back stack. Prepare is the start: the bottom bar switches between the
 * destinations (Back from Slice or Print returns to Prepare, then leaves the app),
 * and screens such as Log or Printer setup are pushed on top of whichever
 * destination opened them, so Back returns to it. Immutable; plain data so it
 * survives rotation and process death as a string.
 */
class BackStack private constructor(val routes: List<Route>) {

    init {
        require(routes.isNotEmpty() && routes.first() == Route.PREPARE) { "Prepare is the start of the back stack" }
    }

    val current: Route get() = routes.last()

    /** The destination highlighted in the bottom bar: the last one visited, also while a screen is open above it. */
    val destination: Destination get() = routes.last { it.isDestination }.destination!!

    /** False at the start, where Back leaves the app. */
    val canGoBack: Boolean get() = routes.size > 1

    /** Switches destination, dropping any screens opened above the old one. */
    fun goTo(destination: Destination): BackStack = when {
        current == Route.of(destination) -> this
        destination == Destination.PREPARE -> START
        else -> BackStack(listOf(Route.PREPARE, Route.of(destination)))
    }

    /** Opens a screen above the current one; opening what is already on top does nothing. */
    fun open(route: Route): BackStack = when {
        route.isDestination -> goTo(route.destination!!)
        current == route -> this
        else -> BackStack(routes + route)
    }

    /** One step back, or null at the start. */
    fun back(): BackStack? = if (canGoBack) BackStack(routes.dropLast(1)) else null

    fun encode(): String = routes.joinToString(",") { it.name }

    override fun equals(other: Any?) = other is BackStack && other.routes == routes
    override fun hashCode() = routes.hashCode()
    override fun toString() = "BackStack(${encode()})"

    companion object {
        val START = BackStack(listOf(Route.PREPARE))

        /** Reads [encode]'s text; anything unreadable gives the start, never a crash. */
        fun decode(text: String?): BackStack {
            val routes = text.orEmpty().split(',').map { name -> Route.entries.firstOrNull { it.name == name } ?: return START }
            if (routes.isEmpty() || routes.first() != Route.PREPARE || routes.size > MAX_DEPTH) return START
            return BackStack(routes)
        }

        private const val MAX_DEPTH = 8
    }
}
