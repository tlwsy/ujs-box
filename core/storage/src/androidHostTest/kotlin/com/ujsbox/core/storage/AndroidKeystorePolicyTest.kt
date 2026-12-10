package com.ujsbox.core.storage

import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class AndroidKeystorePolicyTest {
    @Test fun releaseEmulatorRequiresHardware() {
        assertFalse(allowSoftwareKeystore(isDebuggable = false, isEmulator = true))
    }

    @Test fun debugPhysicalDeviceRequiresHardware() {
        assertFalse(allowSoftwareKeystore(isDebuggable = true, isEmulator = false))
    }

    @Test fun releasePhysicalDeviceRequiresHardware() {
        assertFalse(allowSoftwareKeystore(isDebuggable = false, isEmulator = false))
    }

    @Test fun debugEmulatorAllowsSoftwareKeystore() {
        assertTrue(allowSoftwareKeystore(isDebuggable = true, isEmulator = true))
    }

    @Test fun recognizesIndividualEmulatorSignatures() {
        for (fingerprint in listOf("generic_x86_64/sdk", "google/sdk_gphone64_x86_64", "google/emulator")) {
            assertTrue(isAndroidEmulator(fingerprint, "", "", ""), fingerprint)
        }
        for (hardware in listOf("ranchu", "goldfish_x86")) {
            assertTrue(isAndroidEmulator("", hardware, "", ""), hardware)
        }
        for (product in listOf("sdk_gphone64_x86_64", "aosp_emulator")) {
            assertTrue(isAndroidEmulator("", "", product, ""), product)
        }
        for (model in listOf("Android Emulator", "Android SDK built for x86")) {
            assertTrue(isAndroidEmulator("", "", "", model), model)
        }
    }

    @Test fun physicalOrUnknownBuildHasNoEmulatorSignature() {
        assertFalse(isAndroidEmulator("google/husky/husky:14/user/release-keys", "husky", "husky", "Pixel 8 Pro"))
        assertFalse(isAndroidEmulator("", "", "", ""))
    }
}
