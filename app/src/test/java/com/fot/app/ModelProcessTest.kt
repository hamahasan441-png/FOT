package com.fot.app

import android.content.Context
import android.content.ContextWrapper
import org.junit.After
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication
import org.robolectric.util.ReflectionHelpers

/** The process that runs the model file opens nothing of the app: two processes must not write the same files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ModelProcessTest {
    @After fun end() = ShadowApplication.setProcessName(null)

    private fun started(process: String): Any? {
        ShadowApplication.setProcessName(process)
        val app = FotApplication()
        ReflectionHelpers.callInstanceMethod<Any?>(ContextWrapper::class.java, app, "attachBaseContext", ReflectionHelpers.ClassParameter.from(Context::class.java, RuntimeEnvironment.getApplication().baseContext))
        app.onCreate()
        return ReflectionHelpers.getField(app, "container")
    }

    @Test fun onlyTheProcessOfTheAppOpensItsData() {
        assertNull(started("com.fot.app:phonemodel"))
        assertNotNull(started("com.fot.app"))
    }
}
