package com.qplay.launcher

/**
 * Registro dos emuladores de Switch que o QPlay sabe abrir (.nsp/.xci).
 * Para suportar um novo emulador basta acrescentar uma linha em [switchEmulators].
 * O QPlay só chama a Activity do emulador por Intent; não copia nem exige modificar o emulador.
 */
data class SwitchEmulator(val label: String, val pkg: String, val activity: String)

val switchEmulators = listOf(
    SwitchEmulator("Lemon", "dev.lemon.lemon_emulator", "dev.lemon.lemon_emu.activities.EmulationActivity"),
    SwitchEmulator("Lemon (spoofed)", "com.antutu.ABenchMark", "dev.lemon.lemon_emu.activities.EmulationActivity"),
    SwitchEmulator("Iron Lemon", "dev.ironlemon.ironlemon_emulator", "dev.ironlemon.ironlemon_emulator.activities.EmulationActivity"),
    SwitchEmulator("Iron Lemon (spoofed)", "com.antutu.benchmark.full", "dev.ironlemon.ironlemon_emulator.activities.EmulationActivity"),
    SwitchEmulator("Eden", "dev.eden.eden_emulator", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Eden (otimizado)", "com.miHoYo.Yuanshen", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Eden Nightly", "dev.eden.eden_nightly", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Citron", "org.citron.citron_emu", "org.citron.citron_emu.activities.EmulationActivity"),
    SwitchEmulator("Citron (spoofed)", "com.antutu.ABenchMark", "org.citron.citron_emu.activities.EmulationActivity"),
    SwitchEmulator("Sudachi", "org.sudachi.sudachi_emu", "org.sudachi.sudachi_emu.activities.EmulationActivity"),
    SwitchEmulator("Sudachi EA", "org.sudachi.sudachi_emu.ea", "org.sudachi.sudachi_emu.activities.EmulationActivity"),
    SwitchEmulator("Suyu", "org.suyu.suyu_emu", "org.suyu.suyu_emu.activities.EmulationActivity"),
    SwitchEmulator("Suyu (alternativo)", "dev.suyu.suyu_emu", "dev.suyu.suyu_emu.activities.EmulationActivity"),
    SwitchEmulator("Uzuy", "org.uzuy.uzuy_emu", "org.uzuy.uzuy_emu.activities.EmulationActivity"),
    SwitchEmulator("Uzuy EA", "org.uzuy.uzuy_emu.ea", "org.uzuy.uzuy_emu.activities.EmulationActivity"),
    SwitchEmulator("Yuzu", "org.yuzu.yuzu_emu", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Yuzu EA", "org.yuzu.yuzu_emu.ea", "org.yuzu.yuzu_emu.activities.EmulationActivity"),
    SwitchEmulator("Skyline", "skyline.emu", "emu.skyline.EmulationActivity"),
    SwitchEmulator("Nyushu", "com.andromeda.androbench2", "org.suyu.suyu_emu.activities.EmulationActivity"),
    SwitchEmulator("Ziunx", "org.Ziunx.Ziunx_emu.ea", "org.yuzu.yuzu_emu.activities.EmulationActivity")
)

val SwitchEmulator.id: String get() = "$pkg/$activity"

/** Pacotes dos emuladores de Switch (usado pelo serviço de acessibilidade). */
val switchEmulatorPackages: Set<String> = switchEmulators.map { it.pkg }.toSet()
