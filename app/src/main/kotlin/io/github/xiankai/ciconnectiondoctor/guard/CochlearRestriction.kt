package io.github.xiankai.ciconnectiondoctor.guard

import android.content.Context
import android.content.SharedPreferences
import io.github.xiankai.ciconnectiondoctor.asha.CochlearHold
import io.github.xiankai.ciconnectiondoctor.asha.HearingAidControl

object CochlearRestriction {

    private const val KEY_BACKGROUND_MODE = "cochlear_background_mode_before_hand_off"
    private const val KEY_BLUETOOTH_REVOKED = "cochlear_bluetooth_revoked_by_hand_off"

    private lateinit var prefs: SharedPreferences

    fun init(context: Context) {
        prefs = context.applicationContext.getSharedPreferences("guard", Context.MODE_PRIVATE)
    }

    val pending: Boolean
        @Synchronized get() = prefs.contains(KEY_BACKGROUND_MODE) || prefs.getBoolean(KEY_BLUETOOTH_REVOKED, false)

    @Synchronized
    fun restrict(control: HearingAidControl): Boolean {
        if (!prefs.contains(KEY_BACKGROUND_MODE)) {
            prefs.edit().putString(KEY_BACKGROUND_MODE, control.cochlearBackgroundMode()).commit()
        }
        return control.setCochlearBackgroundMode(CochlearHold.RESTRICTED_MODE)
    }

    @Synchronized
    fun revokeBluetooth(control: HearingAidControl): Boolean {
        prefs.edit().putBoolean(KEY_BLUETOOTH_REVOKED, true).commit()
        return control.setCochlearBluetoothGranted(false)
    }

    @Synchronized
    fun release(control: HearingAidControl): Boolean {
        val bluetoothBack = !prefs.getBoolean(KEY_BLUETOOTH_REVOKED, false) || control.setCochlearBluetoothGranted(true)
        if (bluetoothBack) prefs.edit().remove(KEY_BLUETOOTH_REVOKED).commit()
        val savedMode = prefs.getString(KEY_BACKGROUND_MODE, null)
        val modeBack = savedMode == null || control.setCochlearBackgroundMode(savedMode)
        if (modeBack) prefs.edit().remove(KEY_BACKGROUND_MODE).commit()
        return bluetoothBack && modeBack
    }
}
