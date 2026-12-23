package io.github.reyvanza.pocketslicer

import androidx.activity.ComponentActivity
import androidx.test.core.app.ActivityScenario
import org.junit.rules.ExternalResource

/**
 * Keeps an empty screen in front while a test talks to the engine without one of the app's own.
 * Some tablets (seen on a TCL with Android 13) freeze every process of an app that shows nothing, its
 * foreground service included, and the test then waits for a slice that stands still.
 */
class OnScreen : ExternalResource() {
    private var screen: ActivityScenario<ComponentActivity>? = null

    override fun before() {
        screen = ActivityScenario.launch(ComponentActivity::class.java)
    }

    override fun after() {
        screen?.close()
    }
}
