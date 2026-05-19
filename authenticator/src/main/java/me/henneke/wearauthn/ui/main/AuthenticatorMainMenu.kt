// Based on PairedDevicesFragment.java of WearMouse, which comes with the following copyright notice
// and is licensed under the Apache License, Version 2.0:
// Copyright 2018 Google LLC All Rights Reserved.


package me.henneke.wearauthn.ui.main

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.nfc.NfcManager
import android.os.Bundle
import android.os.Handler
import android.os.ResultReceiver
import android.preference.ListPreference
import android.preference.Preference
import android.preference.PreferenceFragment
import android.preference.SwitchPreference
import android.support.wearable.view.AcceptDenyDialog
import android.text.Html
import android.view.View
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import me.henneke.wearauthn.BuildConfig
import me.henneke.wearauthn.LogLevel
import me.henneke.wearauthn.Logging
import me.henneke.wearauthn.R
import me.henneke.wearauthn.bthid.HidDataSender
import me.henneke.wearauthn.bthid.HidDeviceProfile
import me.henneke.wearauthn.bthid.canUseAuthenticator
import me.henneke.wearauthn.bthid.hasCompatibleBondedDevice
import me.henneke.wearauthn.fido.context.AuthenticatorContext
import me.henneke.wearauthn.fido.context.armUserVerificationFuse
import me.henneke.wearauthn.fido.context.getUserVerificationState
import me.henneke.wearauthn.fido.nfc.NfcAuthenticatorService
import me.henneke.wearauthn.fido.nfc.NfcAuthenticatorService.NfcUserPresenceGate
import me.henneke.wearauthn.i
import me.henneke.wearauthn.isDeveloperModeEnabled
import me.henneke.wearauthn.sync.UnlockComplicationListenerService
import me.henneke.wearauthn.ui.ConfirmDeviceCredentialActivity
import me.henneke.wearauthn.ui.EXTRA_CONFIRM_DEVICE_CREDENTIAL_RECEIVER
import me.henneke.wearauthn.ui.bluetoothAdapter
import me.henneke.wearauthn.ui.defaultSharedPreferences
import me.henneke.wearauthn.ui.hasBluetoothPermissions
import me.henneke.wearauthn.ui.openPhoneAppOrListing
import me.henneke.wearauthn.ui.showToast
import me.henneke.wearauthn.w
import kotlin.coroutines.CoroutineContext

@ExperimentalUnsignedTypes
class AuthenticatorMainMenu : PreferenceFragment(), CoroutineScope, Logging {

    override val TAG = "AuthenticatorMainMenu"

    override val coroutineContext: CoroutineContext
        get() = Dispatchers.IO + SupervisorJob()

    private var hidDeviceProfile: HidDeviceProfile? = null

    private val bondedDeviceEntries = mutableSetOf<AuthenticatorHostDeviceEntry>()

    private lateinit var bluetoothSettingsPreference: Preference
    private lateinit var discoverableSwitchPreference: SwitchPreference
    private lateinit var bluetoothPermissionsPreference: Preference
    private lateinit var nfcSettingsPreference: Preference
    private lateinit var singleFactorModeSwitchPreference: SwitchPreference
    private lateinit var manageCredentialsPreference: Preference
    private lateinit var supportPreference: Preference

    private lateinit var armNfcPreference: Preference
    private lateinit var armNfcTimerPreference : Preference
    private val uiHandler = Handler()


    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.preferences_authenticator)
    }

    override fun onActivityCreated(savedInstanceState: Bundle?) {
        super.onActivityCreated(savedInstanceState)
        // Enable rotary wheel scrolling.
        view?.requestFocus()
    }

    override fun onViewCreated(view: View?, savedInstanceState: Bundle?) {
        super.onViewCreated(view, savedInstanceState)
        /*
        bluetoothSettingsPreference =
            findPreference(getString(R.string.preference_bluetooth_settings_key))
        discoverableSwitchPreference =
            findPreference(getString(R.string.preference_discoverable_key)) as SwitchPreference
        bluetoothPermissionsPreference =
            findPreference(getString(R.string.preference_bluetooth_permissions_key))
        bluetoothPermissionsPreference.setOnPreferenceClickListener {
            if (!context.hasBluetoothPermissions) {
                requestPermissions(
                    arrayOf(
                        Manifest.permission.BLUETOOTH_CONNECT,
                        Manifest.permission.BLUETOOTH_SCAN,
                        Manifest.permission.BLUETOOTH_ADVERTISE,
                        Manifest.permission.BLUETOOTH,
                    ),
                    REQUEST_CODE_REQUEST_BLUETOOTH_PERMISSIONS
                )
            }
            true
        }
        nfcSettingsPreference = findPreference(getString(R.string.preference_nfc_settings_key))
        singleFactorModeSwitchPreference =
            findPreference(getString(R.string.preference_single_factor_mode_key)) as SwitchPreference
        manageCredentialsPreference =
            findPreference(getString(R.string.preference_credential_management_key))
        with(findPreference(getString(R.string.preference_about_key))) {
            intent = Intent(context, AboutActivity::class.java)
            intent.`package` = BuildConfig.APPLICATION_ID
        }
        supportPreference = findPreference(getString(R.string.preference_support_key))
        */

        armNfcPreference = findPreference(getString(R.string.preference_arm_nfc_key))
        armNfcPreference.setOnPreferenceClickListener({
            NfcUserPresenceGate.arm()
            uiHandler.removeCallbacks(armTimerRunnable)
            uiHandler.post(armTimerRunnable)
            true
        })
        armNfcTimerPreference = findPreference(("preference_arm_nfc_timer_key"))

/*
        preferenceScreen.removePreference(discoverableSwitchPreference)
        preferenceScreen.removePreference(bluetoothPermissionsPreference)
        preferenceScreen.removePreference(nfcSettingsPreference)
        preferenceScreen.removePreference(singleFactorModeSwitchPreference)
        preferenceScreen.removePreference(manageCredentialsPreference)
        preferenceScreen.removePreference(supportPreference)
        preferenceScreen.removePreference(findPreference(getString(R.string.preference_about_key)))
        preferenceScreen.removePreference(bluetoothSettingsPreference)
  */  }

    override fun onResume() {
        super.onResume()
        /**
         *
        context?.registerReceiver(
            bluetoothBroadcastReceiver, IntentFilter().apply {
                addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
                addAction(BluetoothAdapter.ACTION_SCAN_MODE_CHANGED)
                addAction(BluetoothDevice.ACTION_BOND_STATE_CHANGED)
                addAction(BluetoothDevice.ACTION_CLASS_CHANGED)
                addAction(BluetoothDevice.ACTION_NAME_CHANGED)
            }
        )
        updateBluetoothStateAndDeviceEntries()
        updateNfcState()
        updateUserVerificationPreferencesState()
        updateDiscoverableState()
        supportPreference.apply {
            val askForSupport = !UnlockComplicationListenerService.isComplicationEnabled(context)
            setTitle(if (askForSupport) R.string.preference_support_not_purchased_title else R.string.preference_support_purchased_title)
            setSummary(if (askForSupport) R.string.preference_support_not_purchased_summary else R.string.preference_support_purchased_summary)
            setOnPreferenceClickListener {
                launch {
                    openPhoneAppOrListing(activity!!)
                }
                true
            }
        }
        updateLogLevelSwitcher()
        **/
    }

    override fun onPause() {
        super.onPause()
    }

    override fun onDetach() {
        super.onDetach()
    }

    private val armTimerRunnable = object : Runnable {
        override fun run() {
            val remaining = NfcUserPresenceGate.getTimer()

            if (remaining > 0) {
                armNfcTimerPreference.summary =
                    "Time remaining: ${remaining}s"

                uiHandler.postDelayed(this, 1000)

            } else {
                armNfcTimerPreference.summary = "Not armed"
            }
        }
    }
}
