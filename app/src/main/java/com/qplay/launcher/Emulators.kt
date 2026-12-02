package com.qplay.launcher

/**
 * Emulador conhecido pelo QPlay. Alguns sistemas usam VIEW com URI; Dolphin usa
 * MAIN + AutoStartFile, pois sua Activity de emulação não é exportada.
 */
data class SwitchEmulator(
    val label: String,
    val pkg: String,
    val activity: String,
    val launchAction: String = "android.intent.action.VIEW",
    val extraName: String? = null,
    val supportedExtensions: Set<String> = setOf("nsp", "xci")
)

val switchEmulators = listOf(
    SwitchEmulator("Lemon", "dev.lemon.lemon_emulator", "dev.lemon.lemon_emu.activities.EmulationActivity"),
    SwitchEmulator("Iron Lemon", "dev.ironlemon.ironlemon_emulator", "dev.ironlemon.ironlemon_emulator.activities.EmulationActivity"),
    SwitchEmulator("Eden", "dev.eden.eden_emulator", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Eden Nightly", "dev.eden.eden_nightly", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Citron", "org.citron.citron_emu", "org.citron.citron_emu.activities.EmulationActivity"),
    SwitchEmulator("Sudachi", "org.sudachi.sudachi_emu", "org.sudachi.sudachi_emu.activities.EmulationActivity"),
    SwitchEmulator("Sudachi EA", "org.sudachi.sudachi_emu.ea", "org.sudachi.sudachi_emu.activities.EmulationActivity"),
    SwitchEmulator("Suyu", "org.suyu.suyu_emu", "org.suyu.suyu_emu.activities.EmulationActivity"),
    SwitchEmulator("Suyu (alternativo)", "dev.suyu.suyu_emu", "dev.suyu.suyu_emu.activities.EmulationActivity"),
    SwitchEmulator("Uzuy", "org.uzuy.uzuy_emu", "org.uzuy.uzuy_emu.activities.EmulationActivity"),
    SwitchEmulator("Uzuy EA", "org.uzuy.uzuy_emu.ea", "org.uzuy.uzuy_emu.activities.EmulationActivity"),
    SwitchEmulator("Yuzu", "org.yuzu.yuzu_emu", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Yuzu EA", "org.yuzu.yuzu_emu.ea", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Skyline", "skyline.emu", "emu.skyline.EmulationActivity"),
    SwitchEmulator("Ziunx", "org.Ziunx.Ziunx_emu.ea", "org.yuzu.yuzu_emu.activities.EmulationActivity"),

    // Wii U: Fractal is a Cemu fork with its own application ID.
    SwitchEmulator(
        "Fractal (Wii U)", "dev.dfd.fractal", "dev.dfd.fractal.emulation.EmulationActivity",
        supportedExtensions = setOf("wua", "wuhb", "wud", "wux", "rpx", "elf", "iso")
    ),
    SwitchEmulator(
        "Cemu (Wii U)", "info.cemu.cemu", "info.cemu.cemu.emulation.EmulationActivity",
        supportedExtensions = setOf("wua", "wuhb", "wud", "wux", "rpx", "elf", "iso")
    ),

    // GameCube / Wii: Dolphin opens games through its exported main activity.
    SwitchEmulator(
        "Dolphin (GameCube / Wii)", "org.dolphinemu.dolphinemu",
        "org.dolphinemu.dolphinemu.ui.main.MainActivity",
        launchAction = "android.intent.action.MAIN",
        extraName = "AutoStartFile",
        supportedExtensions = setOf("gcm", "gcz", "rvz", "wbfs", "ciso", "wia", "wad", "dol", "tgc", "dff", "iso")
    )
)

val SwitchEmulator.id: String get() = "$pkg/$activity"

val switchEmulatorPackages: Set<String> = switchEmulators.map { it.pkg }.toSet()
