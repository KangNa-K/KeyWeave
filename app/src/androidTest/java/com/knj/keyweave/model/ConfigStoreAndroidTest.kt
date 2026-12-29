package com.knj.keyweave.model

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConfigStoreAndroidTest {
    @Test
    fun readsHidSettingsWithNewAndUnknownFieldsFromTheAppDataFile() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val file = context.filesDir.resolve("mapping-v1.json")
        file.writeText(
            """
                {
                  "version": 5,
                  "hidSettings": {
                    "left": {
                      "mode": "SCAN_CODE",
                      "joyConSleep": { "enabled": true, "idleMinutes": 5 },
                      "futureHidSetting": { "enabled": true }
                    }
                  }
                }
            """.trimIndent(),
        )

        try {
            val store = ConfigStore(context.filesDir)

            assertNull(store.loadError.value)
            assertEquals(
                JoyConSleepSettings(enabled = true, idleMinutes = 5),
                store.config.value.hidSettings.getValue("left").joyConSleep,
            )
        } finally {
            file.delete()
        }
    }
}
