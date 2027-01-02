package moe.n4tsu.dextop

/**
 * OSS extension point for device support. Keep a rule as narrow as possible.
 * Model/fingerprint-specific workarounds must never be added to a manufacturer-wide rule.
 */
internal object DeviceProfiles {
    val rules: List<DesktopEnvironmentRule> = listOf(
        // Samsung devices use standard AOSP Android Desktop / Plasma APIs rather than
        // Samsung DeX so non-root sessions stay independent of OEM DeX firmware and
        // remain compatible with Android 16, 17, and 18+.
        DesktopEnvironmentRule(
            "samsung_trifold",
            DeviceMatch(manufacturers = setOf("samsung"), devices = setOf("q7mq"), minSdk = 36)
        ) { identity ->
            DesktopEnvironmentRegistry.aospFreeform(identity).copy(autoResizeWithHostDisplay = true)
        },
        DesktopEnvironmentRule(
            "samsung_carrier_model",
            DeviceMatch(modelPrefixes = setOf("scv", "scg", "sc"))
        ) { identity ->
            DesktopEnvironmentRegistry.aospFreeform(identity)
        },
        DesktopEnvironmentRule("samsung_android_desktop", DeviceMatch(manufacturers = setOf("samsung"))) { identity ->
            DesktopEnvironmentRegistry.aospFreeform(identity)
        },
        // Xperia Launcher starts SecondaryDisplayLauncher on the trusted
        // recording display, which pauses the mirror (verified on A401SO,
        // Android 16), and opens Plasma v2 apps as freeform windows on their
        // application displays at 60 Hz, and its keyboard closes whenever the
        // Plasma overlay takes focus. On Android 15 (verified on SO-51D) Plasma v2
        // cannot use accessibility overlays on the overlay display, and the
        // mirror keeps a stale transform after rotation. Otherwise the AOSP
        // profile applies.
        DesktopEnvironmentRule("sony_xperia", DeviceMatch(manufacturers = setOf("sony"))) { identity ->
            DesktopEnvironmentRegistry.aospFreeform(identity)
                .copy(
                    id = "sony_xperia",
                    defaultWindowManager = "dextop_book",
                    untrustedMirrorDisplay = true,
                    fullscreenApplicationDisplays = true,
                    passivePlasmaShellFocus = true,
                    maxRateApplicationDisplays = true,
                    plasmaApplicationOverlay = identity.sdk <= 35,
                    rebuildMirrorAfterLiveResize = identity.sdk <= 35,
                    // Gboard cannot attach its candidate/floating window to a private
                    // app display. Public app displays have system decorations disabled
                    // by showImeInside, while the recording display stays untrusted.
                    privateApplicationDisplays = false,
                    // Android 16 uses an overlay desktop here, not phoneOwnedDisplay.
                    // An unassociated hot-plugged mouse follows the focused app display.
                    pinPhysicalMouseToDesktop = true,
                    directDeckKeyboardToApp = true,
                    directPlasmaDisplay = identity.sdk <= 35,
                )
        },
        // HyperOS starts SecondaryDisplayLauncher on the recording display, gives
        // overlay-display windows the phone's portrait bounds, and reports the
        // phone's size and density as overrides on new virtual displays (even
        // after a reset). A directly rendered VirtualDisplay with explicitly pinned
        // metrics avoids these paths. First verified on Xiaomi 14 Ultra
        // (24030PN60G, Android 16) and applied to every Xiaomi, Redmi and POCO
        // device, which share HyperOS / MIUI.
        DesktopEnvironmentRule("xiaomi_hyperos", DeviceMatch(manufacturers = setOf("xiaomi", "redmi", "poco"))) { identity ->
            DesktopEnvironmentRegistry.vendorFreeform(identity, "xiaomi_hyperos", "nativeHyperosMiuiDesktop")
                .copy(
                    directPlasmaDisplay = true,
                    untrustedMirrorDisplay = true,
                    fullscreenApplicationDisplays = true,
                    // Public: Gboard can draw its candidates and toolbar only on a display it may
                    // add windows to. System decorations are switched off on each one instead.
                    passivePlasmaShellFocus = true,
                    defaultWindowManager = "dextop_book",
                )
        },
        vendor("coloros_family", setOf("oppo", "realme", "oneplus"), "nativeColorosDesktop"),
        vendor("vivo_family", setOf("vivo", "iqoo"), "nativeOriginosFuntouchOsDesktop"),
        vendor("huawei_emui", setOf("huawei"), "nativeHuaweiEmuiDesktop"),
        vendor("honor_magicos", setOf("honor"), "nativeHonorMagicosDesktop"),
        vendor("motorola_lenovo", setOf("motorola", "lenovo"), "nativeMotorolaLenovoDesktop"),
        vendor("asus_zenui", setOf("asus", "rog"), "nativeAsusZenuiRogUiDesktop"),
        vendor("nothing_os", setOf("nothing"), "nativeNothingOsDesktop"),
        vendor("pixel_android", setOf("google"), "nativePixelAndroidDesktop")
    )

    private fun vendor(id: String, manufacturers: Set<String>, stringKey: String) =
        DesktopEnvironmentRule(id, DeviceMatch(manufacturers = manufacturers)) { identity ->
            DesktopEnvironmentRegistry.vendorFreeform(identity, id, stringKey)
        }
}
