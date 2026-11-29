package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

  @Test
  fun `read string from context`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val appName = context.getString(R.string.app_name)
    assertEquals("LetzteMeile", appName)
  }

  @Test
  fun `verify exit dialog strings exist and match specifications`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("2× Zurück drücken, um die App zu beenden", context.getString(R.string.exit_dialog_message))
    assertEquals("Nav beenden", context.getString(R.string.exit_dialog_btn_finish))
    assertEquals("Nav in den Hintergrund", context.getString(R.string.exit_dialog_btn_background))
  }

  @Test
  fun `verify TlsSecurityProviderManager installs without crashing`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    com.example.data.remote.TlsSecurityProviderManager.install(context)
    val providers = java.security.Security.getProviders()
    org.junit.Assert.assertTrue(providers.isNotEmpty())
  }

  @Test
  fun `verify performance mode strings exist and match specifications`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    assertEquals("Performance-Modus", context.getString(R.string.performance_mode_dialog_title))
    assertEquals(
      "Du verwendest ein älteres Android-Gerät. Möchtest du in den Performance-Modus wechseln? Du kannst die Auswahl jederzeit in den Einstellungen ändern.",
      context.getString(R.string.performance_mode_dialog_message)
    )
    assertEquals("Ja", context.getString(R.string.performance_mode_dialog_btn_yes))
    assertEquals("Nein", context.getString(R.string.performance_mode_dialog_btn_no))
    assertEquals("Performance-Modus (für ältere Geräte)", context.getString(R.string.settings_performance_mode_title))
  }

  @Test
  @Config(sdk = [29])
  fun `verify DeviceHardwareHelper detects SDK 29 as older device`() {
    val context = ApplicationProvider.getApplicationContext<Context>()
    val isOlder = com.example.domain.DeviceHardwareHelper.isOlderOrLowSpecDevice(context)
    org.junit.Assert.assertTrue(isOlder)
  }
}
