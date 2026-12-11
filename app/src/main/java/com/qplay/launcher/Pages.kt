package com.qplay.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Apps
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Favorite
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.SportsEsports
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.Slider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.qplay.launcher.ui.ButtonHint
import com.qplay.launcher.ui.LocalUiSound
import com.qplay.launcher.ui.SwitchButton
import com.qplay.launcher.ui.SwitchColors
import com.qplay.launcher.ui.SwitchListItem
import com.qplay.launcher.ui.SwitchPage
import com.qplay.launcher.ui.SwitchTextField
import com.qplay.launcher.ui.SwitchTileFrame
import com.qplay.launcher.ui.gamepadA
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** App instalado que pode aparecer na biblioteca. */
data class InstalledApp(val name: String, val packageName: String, val isGame: Boolean, val icon: ImageBitmap? = null)
data class EmulatorOption(val id: String, val label: String, val packageName: String, val icon: ImageBitmap? = null)

private val BackOk = listOf(ButtonHint("B", "Voltar"), ButtonHint("A", "OK"))

/* ================================================================== */
/* Configurações                                                        */
/* ================================================================== */

private val SettingsCategories = listOf("Perfil", "Aparência", "Biblioteca", "Imagens", "Acessibilidade", "Sistema")
private val AccentChoices = listOf(Color(0xFF35BCEB), Color(0xFF8B72E8), Color(0xFF56C58A), Color(0xFFE6A64A), Color(0xFFE45B68))

@Composable
fun SettingsPage(
    category: String,
    onCategory: (String) -> Unit,
    displayName: String,
    onDisplayName: (String) -> Unit,
    avatar: ImageBitmap?,
    onPickAvatar: () -> Unit,
    onRemoveAvatar: () -> Unit,
    onAccent: (Color?) -> Unit,
    darkMode: Boolean,
    onDarkMode: (Boolean) -> Unit,
    folderLabel: String,
    onPickFolder: () -> Unit,
    onApps: () -> Unit,
    onRefresh: () -> Unit,
    libraryFilter: String,
    onFilter: (String) -> Unit,
    hiddenGames: List<Pair<String, String>>,
    onRestoreHidden: (String) -> Unit,
    onClearCatalog: () -> Unit,
    emulatorOptions: List<EmulatorOption>,
    defaultEmulator: String,
    onDefaultEmulator: (String) -> Unit,
    nupOptions: List<EmulatorOption>,
    defaultNupApp: String,
    onDefaultNupApp: (String) -> Unit,
    peanutsStatus: String,
    version: String,
    updateStatus: String,
    updateAvailable: Boolean,
    onCheckUpdates: () -> Unit,
    uiSoundsEnabled: Boolean,
    onUiSoundsEnabled: (Boolean) -> Unit,
    uiSoundVolume: Float,
    onUiSoundVolume: (Float) -> Unit,
    onAccessibilitySettings: () -> Unit,
    accessibilityEnabled: Boolean,
    onRestrictedSettings: () -> Unit,
    gameMenuEnabled: Boolean,
    onGameMenuEnabled: (Boolean) -> Unit,
    closePrevious: Boolean,
    onClosePrevious: (Boolean) -> Unit,
    forceStopEnabled: Boolean,
    onForceStopEnabled: (Boolean) -> Unit,
    forceStopReady: Boolean
) {
    SwitchPage(title = "Configurações", subtitle = "Switch $version", hints = BackOk) { u ->
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { delay(80); runCatching { first.requestFocus() } }
        val body = (u.value * 0.032f).sp
        Row(Modifier.fillMaxSize()) {
            Column(
                Modifier.width(u * 0.62f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(u * 0.012f)
            ) {
                SettingsCategories.forEachIndexed { i, c ->
                    SwitchListItem(c, c == category, { onCategory(c) }, if (i == 0) Modifier.focusRequester(first) else Modifier)
                }
            }
            Spacer(Modifier.width(u * 0.04f))
            Box(Modifier.width(1.dp).fillMaxHeight().background(SwitchColors.Border))
            Spacer(Modifier.width(u * 0.04f))
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(u * 0.025f)
            ) {
                Text(category, color = SwitchColors.Ink, fontSize = (u.value * 0.045f).sp, fontWeight = FontWeight.Medium)
                when (category) {
                    "Perfil" -> {
                        Text("Personalize sua identidade no Switch.", color = SwitchColors.Muted, fontSize = body)
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 0.04f)) {
                            Box(
                                Modifier.size(u * 0.2f).shadow(2.dp, CircleShape).clip(CircleShape).background(Color(0xFF7FDDEB))
                                    .border(3.dp, SwitchColors.Surface, CircleShape),
                                contentAlignment = Alignment.Center
                            ) {
                                if (avatar != null) Image(bitmap = avatar, contentDescription = "Avatar", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                else Icon(Icons.Rounded.Person, null, tint = Color.White, modifier = Modifier.size(u * 0.11f))
                            }
                            Column(verticalArrangement = Arrangement.spacedBy(u * 0.02f)) {
                                SwitchButton("Escolher foto", onPickAvatar, icon = Icons.Rounded.Image)
                                if (avatar != null) SwitchButton("Remover foto", onRemoveAvatar, icon = Icons.Rounded.Delete)
                            }
                        }
                        SwitchTextField(
                            label = "Nome do perfil", value = displayName, onValueChange = onDisplayName,
                            title = "Insira um apelido para este usuário.", subtitle = "Isto pode ser alterado a qualquer momento.",
                            maxLength = 16, modifier = Modifier.fillMaxWidth(0.85f)
                        )
                    }
                    "Aparência" -> {
                        Text("Escolha o tema e a cor de destaque do Switch.", color = SwitchColors.Muted, fontSize = body)
                        Row(horizontalArrangement = Arrangement.spacedBy(u * 0.02f), verticalAlignment = Alignment.CenterVertically) {
                            SwitchButton("Modo claro", { onDarkMode(false) }, primary = !darkMode)
                            SwitchButton("Modo escuro", { onDarkMode(true) }, primary = darkMode)
                        }
                        Text("Cor de destaque da seleção", color = SwitchColors.Muted, fontSize = body)
                        Row(horizontalArrangement = Arrangement.spacedBy(u * 0.03f), verticalAlignment = Alignment.CenterVertically) {
                            Swatch(null, SwitchColors.customAccent == null, u * 0.085f) { onAccent(null) }
                            AccentChoices.forEach { c -> Swatch(c, SwitchColors.customAccent == c, u * 0.085f) { onAccent(c) } }
                        }
                        Text("O primeiro círculo restaura as cores originais do Switch.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                    }
                    "Biblioteca" -> {
                        Text("Pasta: $folderLabel", color = SwitchColors.Ink, fontSize = body, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Row(horizontalArrangement = Arrangement.spacedBy(u * 0.02f)) {
                            SwitchButton("Pasta de jogos", onPickFolder, icon = Icons.Rounded.FolderOpen)
                            SwitchButton("Aplicativos", onApps, icon = Icons.Rounded.Apps)
                        }
                        SwitchButton("Atualizar biblioteca", onRefresh, icon = Icons.Rounded.Refresh)
                        Text("Emulador favorito para jogos .nsp/.xci", color = SwitchColors.Muted, fontSize = body)
                        Text("Toque no logo para definir o aplicativo padrão.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                        EmulatorOptionGrid(emulatorOptions, defaultEmulator, onDefaultEmulator, u)
                        Text(
                            "Automático usa o primeiro emulador reconhecido pelo QPlay. Cada jogo também pode ter sua própria escolha em Personalizar > Emulador.",
                            color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp
                        )
                        Text("Aplicativo favorito para arquivos .NUP", color = SwitchColors.Muted, fontSize = body)
                        if (nupOptions.isEmpty()) {
                            Text("Nenhum app compatível com .NUP foi detectado. O Peanuts aparecerá aqui quando estiver instalado.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                        } else {
                            EmulatorOptionGrid(nupOptions, defaultNupApp, onDefaultNupApp, u)
                        }
                        Text(
                            "Por enquanto, o QPlay usa a integração própria do Peanuts para abrir .NUP. Aplicativos como leitores de PDF não serão listados.",
                            color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp
                        )
                        Text("Mostrar na tela inicial", color = SwitchColors.Muted, fontSize = body)
                        Row(horizontalArrangement = Arrangement.spacedBy(u * 0.02f)) {
                            listOf("Todos", "Favoritos", "Grupos").forEach { f ->
                                SwitchButton(f, { onFilter(f) }, primary = libraryFilter == f)
                            }
                        }
                        Text("Jogos ocultos", color = SwitchColors.Muted, fontSize = body)
                        if (hiddenGames.isEmpty()) {
                            Text("Nenhum jogo oculto.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                        } else {
                            hiddenGames.forEach { (key, name) ->
                                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(u * 0.02f)) {
                                    Text(name, color = SwitchColors.Ink, fontSize = (u.value * 0.027f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    SwitchButton("Restaurar", { onRestoreHidden(key) }, icon = Icons.Rounded.Refresh)
                                }
                            }
                        }
                    }
                    "Imagens" -> {
                        Text(
                            "As capas vêm do catálogo público de ícones do Switch. Segure um jogo na tela inicial, abra Personalizar e use Buscar capa.",
                            color = SwitchColors.Muted, fontSize = body
                        )
                        SwitchButton("Limpar cache do catálogo", onClearCatalog, icon = Icons.Rounded.Delete)
                    }
                    "Acessibilidade" -> {
                        Text(
                            "Home Menu: menu rápido do botão HOME do controle durante os jogos (continuar, fechar jogo, apps abertos). Para funcionar, ative o Home Menu na acessibilidade do Android. Siga os 3 passos:",
                            color = SwitchColors.Muted, fontSize = body
                        )
                        Text(
                            "Passo 1 — Abra a Acessibilidade, entre em “Aplicativos instalados” (ou “Serviços”) e toque em Home Menu. O Android vai avisar que a configuração está restrita; pode voltar.",
                            color = SwitchColors.Ink, fontSize = (u.value * 0.028f).sp
                        )
                        SwitchButton("1. Abrir Acessibilidade", onAccessibilitySettings)
                        Text(
                            "Passo 2 — Abra as informações do app, toque nos três pontinhos (⋮) no canto e escolha “Permitir configurações restritas”.",
                            color = SwitchColors.Ink, fontSize = (u.value * 0.028f).sp
                        )
                        SwitchButton("2. Permitir configurações restritas", onRestrictedSettings)
                        Text(
                            "Passo 3 — Volte à Acessibilidade, toque em Home Menu, ligue o interruptor e confirme em Permitir.",
                            color = SwitchColors.Ink, fontSize = (u.value * 0.028f).sp
                        )
                        SwitchButton(
                            if (accessibilityEnabled) "3. Home Menu ativado" else "3. Abrir Acessibilidade e ligar o Home Menu",
                            onAccessibilitySettings,
                            primary = accessibilityEnabled
                        )
                        SwitchButton(
                            if (gameMenuEnabled) "Menu do jogo pelo botão HOME: ligado" else "Menu do jogo pelo botão HOME: desligado",
                            { onGameMenuEnabled(!gameMenuEnabled) },
                            primary = gameMenuEnabled
                        )
                        Text(
                            "Desligado, o Home Menu não intercepta nenhuma tecla do controle. Se algum jogo deixar de reconhecer o controle, desligue para testar.",
                            color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp
                        )
                        SwitchButton(
                            if (closePrevious) "Encerrar jogo anterior ao abrir outro: ligado" else "Encerrar jogo anterior ao abrir outro: desligado",
                            { onClosePrevious(!closePrevious) },
                            primary = closePrevious
                        )
                        Text(
                            "Ligado, o QPlay encerra o emulador em segundo plano e abre o jogo do zero. Desligado, abre direto, como antes.",
                            color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp
                        )
                        SwitchButton(
                            if (forceStopEnabled) "Parada forçada do Peanuts: ligada" else "Parada forçada do Peanuts: desligada",
                            { onForceStopEnabled(!forceStopEnabled) },
                            primary = forceStopEnabled
                        )
                        Text(
                            if (forceStopReady)
                                "Antes de abrir outro jogo no Peanuts, o QPlay toca em Forçar parada nas informações do app (você verá a tela por ~2 s). Resolve o erro “this process runs the host of…”."
                            else
                                "Para usar, desligue e ligue de novo o Home Menu em Acessibilidade (ele ganhou a permissão de ler a tela). Enquanto isso, o QPlay usa o método simples.",
                            color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp
                        )
                        var diag by remember { mutableStateOf("") }
                        LaunchedEffect(accessibilityEnabled) {
                            while (true) {
                                diag = ServiceDiag.summary(accessibilityEnabled)
                                delay(500)
                            }
                        }
                        Text("Diagnóstico do serviço", color = SwitchColors.Ink, fontSize = body)
                        Text(diag, color = SwitchColors.Muted, fontSize = (u.value * 0.024f).sp)
                    }
                    else -> {
                        Text(peanutsStatus, color = SwitchColors.Ink, fontSize = body)
                        Text("Atualizações do QPlay", color = SwitchColors.Muted, fontSize = body)
                        SwitchButton(if (updateAvailable) "Instalar atualização" else "Verificar atualização", onCheckUpdates, icon = Icons.Rounded.Refresh)
                        Text(updateStatus, color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                        Text("As versões oficiais são publicadas pelo GitHub. Ao encontrar uma nova versão, o Android pedirá confirmação para instalar por cima da atual.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                        Text("Efeitos sonoros da interface", color = SwitchColors.Muted, fontSize = body)
                        SwitchButton(
                            if (uiSoundsEnabled) "Sons ligados" else "Sons desligados",
                            { onUiSoundsEnabled(!uiSoundsEnabled) },
                            primary = uiSoundsEnabled
                        )
                        Text("Volume dos efeitos: ${uiSoundVolume.toInt()}%", color = SwitchColors.Muted, fontSize = body)
                        Slider(
                            value = uiSoundVolume,
                            onValueChange = onUiSoundVolume,
                            valueRange = 0f..100f,
                            enabled = uiSoundsEnabled
                        )
                        Text("Cliques curtos ao navegar e confirmar, com volume ajustável.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun Swatch(color: Color?, selected: Boolean, size: androidx.compose.ui.unit.Dp, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val uiSound = LocalUiSound.current
    val activate = { uiSound(true); onClick() }
    val fill = color ?: Color(0xFF1FC6B5)
    Box(
        Modifier
            .size(size)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) uiSound(false) }
            .gamepadA(activate)
            .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = activate)
            .shadow(2.dp, CircleShape)
            .background(fill, CircleShape)
            .border(
                if (focused || selected) 4.dp else 2.dp,
                if (focused) SwitchColors.Cyan else if (selected) SwitchColors.Ink else SwitchColors.Surface,
                CircleShape
            )
    )
}

/* ================================================================== */
/* Personalizar jogo                                                    */
/* ================================================================== */

@Composable
fun EditPage(
    gameName: String,
    draftTitle: String,
    onDraftTitle: (String) -> Unit,
    draftGroup: String,
    onDraftGroup: (String) -> Unit,
    emulatorOptions: List<EmulatorOption>,
    draftEmulator: String,
    onDraftEmulator: (String) -> Unit,
    isNupGame: Boolean,
    isAndroidNative: Boolean,
    nupOptions: List<EmulatorOption>,
    draftNupApp: String,
    onDraftNupApp: (String) -> Unit,
    draftTitleId: String = "",
    onDraftTitleId: (String) -> Unit = {},
    favorite: Boolean,
    onFavorite: (Boolean) -> Unit,
    cover: ImageBitmap?,
    onSearchCover: () -> Unit,
    onGallery: () -> Unit,
    onRemoveCover: () -> Unit,
    onHideGame: () -> Unit,
    onSave: () -> Unit,
    onCancel: () -> Unit
) {
    var selectedSection by remember { mutableStateOf("Informações do software") }
    val sections = buildList {
        add("Informações do software")
        add("Nome do jogo")
        add("Grupo / coleção")
        if (!isAndroidNative) add("Emulador")
        add("Favoritos")
        add("Ocultar jogo")
        add("Capa do jogo")
    }
    val firstSection = remember { FocusRequester() }
    LaunchedEffect(Unit) { delay(80); runCatching { firstSection.requestFocus() } }

    SwitchPage(title = "Personalizar jogo", subtitle = gameName, hints = BackOk) { u ->
        Column(Modifier.fillMaxSize()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = u * 0.025f, vertical = u * 0.012f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text(draftTitle.ifBlank { gameName }, color = SwitchColors.Ink, fontSize = (u.value * 0.038f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text("BIBLIOTECA DE JOGOS", color = SwitchColors.Muted, fontSize = (u.value * 0.019f).sp, letterSpacing = 1.sp)
                }
                Spacer(Modifier.weight(1f))
                CompactEditAction("Salvar", Icons.Rounded.Check, onSave, u, accent = true)
            }
            Box(Modifier.fillMaxWidth().height(1.dp).background(SwitchColors.Border))
            Row(
                Modifier.fillMaxSize().padding(horizontal = u * 0.025f, vertical = u * 0.014f),
                horizontalArrangement = Arrangement.spacedBy(u * 0.025f)
            ) {
                Column(
                    Modifier.weight(0.29f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(u * 0.006f)
                ) {
                    sections.forEachIndexed { index, section ->
                        SwitchListItem(section, selectedSection == section, { selectedSection = section },
                            if (index == 0) Modifier.focusRequester(firstSection) else Modifier)
                    }
                    Spacer(Modifier.height(u * 0.008f))
                    CompactEditAction("Cancelar", Icons.Rounded.Close, onCancel, u)
                }
                Box(Modifier.width(1.dp).fillMaxHeight().background(SwitchColors.Border))
                Column(
                    Modifier.weight(0.71f).fillMaxHeight().verticalScroll(rememberScrollState())
                        .padding(start = u * 0.02f, end = u * 0.012f),
                    verticalArrangement = Arrangement.spacedBy(u * 0.018f)
                ) {
                    Text(selectedSection, color = SwitchColors.Teal, fontSize = (u.value * 0.038f).sp, fontWeight = FontWeight.Medium)
                    when (selectedSection) {
                        "Informações do software" -> {
                            Text("Resumo deste jogo na sua biblioteca.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                            Row(
                                Modifier.fillMaxWidth().padding(top = u * 0.012f),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(u * 0.022f)
                            ) {
                                Box(Modifier.size(u * 0.17f).clip(RoundedCornerShape(2.dp)).background(SwitchColors.Card), contentAlignment = Alignment.Center) {
                                    if (cover != null) Image(bitmap = cover, contentDescription = "Capa", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    else Icon(Icons.Rounded.SportsEsports, null, tint = SwitchColors.Muted, modifier = Modifier.size(u * 0.075f))
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(u * 0.012f)) {
                                    Text(draftTitle.ifBlank { gameName }, color = SwitchColors.Ink, fontSize = (u.value * 0.033f).sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                    Text(if (favorite) "Favorito" else "Não favoritado", color = SwitchColors.Muted, fontSize = (u.value * 0.025f).sp)
                                    Text(draftGroup.ifBlank { "Sem coleção" }, color = SwitchColors.Muted, fontSize = (u.value * 0.025f).sp)
                                }
                            }
                        }
                        "Nome do jogo" -> {
                            Text("Nome exibido na biblioteca.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                            SwitchTextField(
                                label = "Nome do jogo", value = draftTitle, onValueChange = onDraftTitle,
                                title = "Insira o nome do jogo.", subtitle = "Este nome aparece na tela inicial.",
                                maxLength = 60, modifier = Modifier.fillMaxWidth(0.88f)
                            )
                        }
                        "Grupo / coleção" -> {
                            Text("Agrupe jogos usando o mesmo nome de coleção.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                            SwitchTextField(
                                label = "Grupo / coleção", value = draftGroup, onValueChange = onDraftGroup,
                                title = "Insira o nome do grupo.", subtitle = "Ex.: Corrida ou Aventura.",
                                maxLength = 30, modifier = Modifier.fillMaxWidth(0.88f)
                            )
                        }
                        "Emulador" -> {
                            if (isNupGame) {
                                Text("Escolha o aplicativo para abrir este arquivo .NUP. Automático usa o favorito definido nas Configurações.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                                EmulatorOptionGrid(nupOptions, draftNupApp, onDraftNupApp, u)
                            } else {
                                Text("Escolha qual aplicativo deve abrir este jogo (.NSP/.XCI). Automático segue o padrão das configurações.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                                EmulatorOptionGrid(emulatorOptions, draftEmulator, onDraftEmulator, u)
                                if (!isAndroidNative) {
                                    Text("Title ID (opcional): para .XCI no Peanuts/Cherry, informe o Title ID que o app mostra para este jogo (16 caracteres). O QPlay o envia junto e o app abre o jogo já adicionado.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                                    SwitchTextField(
                                        label = "Title ID", value = draftTitleId, onValueChange = onDraftTitleId,
                                        title = "Insira o Title ID.", subtitle = "16 dígitos hexadecimais. Ex.: 0100XXXXXXXXXXXX.",
                                        maxLength = 16, modifier = Modifier.fillMaxWidth(0.88f)
                                    )
                                }
                            }
                        }
                        "Favoritos" -> {
                            CompactEditAction(
                                if (favorite) "Remover dos favoritos" else "Adicionar aos favoritos",
                                Icons.Rounded.Favorite,
                                { onFavorite(!favorite) }, u, accent = favorite
                            )
                        }
                        "Ocultar jogo" -> {
                            Text("O jogo sai da biblioteca principal, mas seus arquivos, capa e configurações continuam salvos.", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                            CompactEditAction("Ocultar da biblioteca", Icons.Rounded.Delete, onHideGame, u, danger = true)
                        }
                        "Capa do jogo" -> {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(u * 0.055f)
                            ) {
                                Box(Modifier.size(u * 0.29f).clip(RoundedCornerShape(2.dp)).background(SwitchColors.Card), contentAlignment = Alignment.Center) {
                                    if (cover != null) Image(bitmap = cover, contentDescription = "Capa atual", contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                                    else Icon(Icons.Rounded.SportsEsports, null, tint = SwitchColors.Muted, modifier = Modifier.size(u * 0.09f))
                                }
                                Column(verticalArrangement = Arrangement.spacedBy(u * 0.009f)) {
                                    CompactEditAction("Buscar capa", Icons.Rounded.Search, onSearchCover, u)
                                    CompactEditAction("Escolher imagem", Icons.Rounded.Image, onGallery, u)
                                    if (cover != null) CompactEditAction("Remover capa", Icons.Rounded.Delete, onRemoveCover, u, danger = true)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CompactEditAction(
    label: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    unit: androidx.compose.ui.unit.Dp,
    accent: Boolean = false,
    danger: Boolean = false
) {
    val tint = when {
        danger -> Color(0xFFE05252)
        accent -> SwitchColors.Teal
        else -> SwitchColors.Ink
    }
    var focused by remember { mutableStateOf(false) }
    val uiSound = LocalUiSound.current
    val activate = { uiSound(true); onClick() }
    val shape = RoundedCornerShape(5.dp)
    Row(
        Modifier.onFocusChanged { focused = it.isFocused; if (it.isFocused) uiSound(false) }
            .clip(shape)
            .then(if (focused) Modifier.border(2.dp, SwitchColors.Cyan, shape) else Modifier)
            .gamepadA(activate)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = activate
            )
            .padding(horizontal = unit * 0.012f, vertical = unit * 0.008f),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(unit * 0.009f)
    ) {
        Icon(icon, contentDescription = label, tint = tint, modifier = Modifier.size(unit * 0.032f))
        Text(label, color = tint, fontSize = (unit.value * 0.026f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/* ================================================================== */
/* Buscar capa (catálogo de ícones do Switch)                           */
/* ================================================================== */

@Composable
fun CoversPage(
    gameName: String,
    platformLabel: String,
    isAmbiguousIso: Boolean,
    selectedPlatform: CoverProviders.Platform?,
    onSelectPlatform: (CoverProviders.Platform) -> Unit,
    query: String,
    onQuery: (String) -> Unit,
    busy: Boolean,
    status: String,
    results: List<CoverCatalog.Hit>,
    onSearch: () -> Unit,
    onApply: (CoverCatalog.Hit) -> Unit
) {
    val focusManager = LocalFocusManager.current
    val search = { focusManager.clearFocus(); onSearch() }
    SwitchPage(
        title = "Buscar capa", subtitle = "$platformLabel • $gameName",
        hints = listOf(ButtonHint("B", "Voltar"), ButtonHint("A", "Aplicar capa"))
    ) { u ->
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(u * 0.015f)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(u * 0.02f), verticalAlignment = Alignment.CenterVertically) {
                SwitchTextField(
                    label = "Nome do jogo (em inglês dá mais resultados)", value = query, onValueChange = onQuery,
                    title = "Buscar capa", subtitle = "Digite o nome do jogo. Em inglês dá mais resultados.",
                    maxLength = 60, onSubmitted = onSearch, modifier = Modifier.weight(1f)
                )
                SwitchButton(if (busy) "Buscando…" else "Buscar", { search() }, icon = Icons.Rounded.Search, primary = true, enabled = query.isNotBlank() && !busy)
            }
            if (isAmbiguousIso) {
                Text("ISO pode ser Wii U, Wii ou GameCube. Escolha a plataforma antes de buscar:", color = SwitchColors.Muted, fontSize = (u.value * 0.026f).sp)
                Row(horizontalArrangement = Arrangement.spacedBy(u * 0.012f)) {
                    listOf(
                        CoverProviders.Platform.WII_U,
                        CoverProviders.Platform.WII,
                        CoverProviders.Platform.GAMECUBE
                    ).forEach { platform ->
                        SwitchButton(
                            platform.label,
                            onClick = { onSelectPlatform(platform) },
                            primary = selectedPlatform == platform,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (busy) {
                    CircularProgressIndicator(color = SwitchColors.Teal, strokeWidth = 2.dp, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                }
                Text(status, color = SwitchColors.Muted, fontSize = (u.value * 0.03f).sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (results.isEmpty()) {
                Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Icon(Icons.Rounded.Image, null, tint = Color(0xFFBDBDBD), modifier = Modifier.size(u * 0.12f))
                        Text(if (busy) "Procurando capas…" else "As capas encontradas aparecem aqui", color = SwitchColors.Muted, fontSize = (u.value * 0.03f).sp)
                    }
                }
            } else {
                LazyVerticalGrid(
                    columns = GridCells.Adaptive(u * 0.29f),
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                    contentPadding = PaddingValues(horizontal = u * 0.02f, vertical = u * 0.025f),
                    horizontalArrangement = Arrangement.spacedBy(u * 0.035f),
                    verticalArrangement = Arrangement.spacedBy(u * 0.035f)
                ) {
                    items(results.size, key = { results[it].url }) { index ->
                        CoverResultTile(results[index]) { onApply(results[index]) }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun CoverResultTile(hit: CoverCatalog.Hit, onClick: () -> Unit) {
    var focused by remember { mutableStateOf(false) }
    val uiSound = LocalUiSound.current
    val activate = { uiSound(true); onClick() }
    val scale by animateFloatAsState(if (focused) 1.05f else 1f, label = "cover-scale")
    val preview by produceState<ImageBitmap?>(null, hit.url) {
        value = withContext(Dispatchers.IO) { CoverCatalog.loadBitmap(hit.url)?.asImageBitmap() }
    }
    val shape = RoundedCornerShape(2.dp)
    Column(
        Modifier
            .zIndex(if (focused) 1f else 0f)
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) uiSound(false) }
            .gamepadA(activate)
            .combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = activate)
            .graphicsLayer { scaleX = scale; scaleY = scale },
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(1f)
                .shadow(if (focused) 10.dp else 3.dp, shape)
                .background(SwitchColors.Card)
                .then(if (focused) Modifier.border(4.dp, SwitchColors.Cyan, shape) else Modifier),
            contentAlignment = Alignment.Center
        ) {
            val p = preview
            if (p != null) Image(bitmap = p, contentDescription = hit.name, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
            else Box(
                Modifier.fillMaxSize().background(Brush.linearGradient(listOf(Color(0xFF46567A), Color(0xFF1F2638)))),
                contentAlignment = Alignment.Center
            ) { Icon(Icons.Rounded.SportsEsports, null, tint = Color(0x99FFFFFF), modifier = Modifier.size(34.dp)) }
        }
        Text(
            hit.name, color = if (focused) SwitchColors.Teal else SwitchColors.Ink, fontSize = 12.sp,
            fontWeight = if (focused) FontWeight.Bold else FontWeight.Normal, maxLines = 2, overflow = TextOverflow.Ellipsis
        )
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EmulatorOptionGrid(
    options: List<EmulatorOption>,
    selected: String,
    onSelect: (String) -> Unit,
    unit: androidx.compose.ui.unit.Dp
) {
    options.chunked(4).forEach { rowOptions ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            rowOptions.forEach { option ->
                var focused by remember { mutableStateOf(false) }
                val uiSound = LocalUiSound.current
                val activate = { uiSound(true); onSelect(option.id) }
                val shape = RoundedCornerShape(6.dp)
                Column(
                    Modifier.weight(1f)
                        .onFocusChanged { focused = it.isFocused; if (it.isFocused) uiSound(false) }
                        .clip(shape)
                        .background(if (selected == option.id) SwitchColors.Surface else SwitchColors.Card)
                        .border(
                            if (focused) 3.dp else 2.dp,
                            if (focused) SwitchColors.Cyan else if (selected == option.id) SwitchColors.Teal else SwitchColors.Border,
                            shape
                        )
                        .gamepadA(activate)
                        .combinedClickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = activate
                        )
                        .padding(vertical = 8.dp, horizontal = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    if (option.icon != null) {
                        Image(bitmap = option.icon, contentDescription = option.label, modifier = Modifier.size(unit * 0.075f), contentScale = ContentScale.Fit)
                    } else {
                        Icon(Icons.Rounded.SportsEsports, contentDescription = option.label, tint = SwitchColors.Muted, modifier = Modifier.size(unit * 0.075f))
                    }
                    Text(
                        option.label,
                        color = if (selected == option.id) SwitchColors.Teal else SwitchColors.Ink,
                        fontSize = (unit.value * 0.021f).sp,
                        fontWeight = if (selected == option.id) FontWeight.Bold else FontWeight.Normal,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = androidx.compose.ui.text.style.TextAlign.Center
                    )
                }
            }
            repeat(4 - rowOptions.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}

/* ================================================================== */
/* Aplicativos (escolher o que aparece na tela inicial)                 */
/* ================================================================== */

@Composable
fun AppsPage(
    apps: List<InstalledApp>,
    selected: Set<String>,
    onToggle: (String) -> Unit,
    onLaunch: (String) -> Unit
) {
    SwitchPage(
        title = "Aplicativos", subtitle = "Marque o que deseja ver na tela inicial. Segure para abrir o app.",
        hints = listOf(ButtonHint("B", "Voltar"), ButtonHint("A", "Marcar"))
    ) { u ->
        val first = remember { FocusRequester() }
        LaunchedEffect(apps.isNotEmpty()) { if (apps.isNotEmpty()) { delay(80); runCatching { first.requestFocus() } } }
        LazyVerticalGrid(
            columns = GridCells.Adaptive(minSize = 112.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            contentPadding = PaddingValues(4.dp),
            modifier = Modifier.fillMaxSize()
        ) {
            items(apps.size, key = { apps[it].packageName }) { index ->
                val app = apps[index]
                AppTile(
                    app,
                    app.packageName in selected,
                    { onToggle(app.packageName) },
                    { onLaunch(app.packageName) },
                    if (index == 0) Modifier.focusRequester(first) else Modifier
                )
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AppTile(app: InstalledApp, selected: Boolean, onToggle: () -> Unit, onLaunch: () -> Unit, modifier: Modifier) {
    var focused by remember { mutableStateOf(false) }
    val uiSound = LocalUiSound.current
    val activate = { uiSound(true); onToggle() }
    val shape = RoundedCornerShape(6.dp)
    Column(
        modifier.fillMaxWidth()
            .onFocusChanged { focused = it.isFocused; if (it.isFocused) uiSound(false) }
            .gamepadA(activate)
            .combinedClickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = activate,
                onLongClick = onLaunch
            )
            .background(SwitchColors.Surface, shape)
            .border(
                if (focused) 3.dp else 2.dp,
                if (focused) SwitchColors.Cyan else if (selected) SwitchColors.Teal else SwitchColors.Border,
                shape
            )
            .padding(8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(1f), contentAlignment = Alignment.Center) {
            if (app.icon != null) {
                Image(bitmap = app.icon, contentDescription = app.name, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxSize().padding(8.dp))
            } else {
                Icon(Icons.Rounded.Apps, null, tint = SwitchColors.Muted, modifier = Modifier.size(42.dp))
            }
            if (selected) {
                Icon(Icons.Rounded.Check, "Selecionado", tint = SwitchColors.Teal, modifier = Modifier.align(Alignment.TopEnd).size(18.dp))
            }
        }
        Text(
            app.name,
            color = if (selected || focused) SwitchColors.Teal else SwitchColors.Ink,
            fontWeight = if (selected || focused) FontWeight.SemiBold else FontWeight.Normal,
            fontSize = 11.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center
        )
        Text(if (app.isGame) "JOGO" else "APP", color = SwitchColors.Muted, fontSize = 8.sp)
    }
}