# Switch — launcher de jogos para Android

**Uma biblioteca de jogos com navegação inspirada em consoles.**

Switch é um launcher Android desenvolvido para organizar e iniciar jogos em uma interface de sala, com foco em controles físicos, telas grandes e uso em modo paisagem.

## Destaques

- **Biblioteca visual:** capas, ícones, favoritos, coleções e personalização dos jogos.
- **Capas personalizadas:** busca de capas e escolha manual de imagens do dispositivo.
- **Emuladores por jogo:** seleção automática ou manual de aplicativos compatíveis com arquivos `.NSP` e `.XCI`.
- **Arquivos `.NUP`:** opções dedicadas para aplicativos integrados, incluindo Peanuts e Banana Native, conforme a versão instalada.
- **Jogos Android nativos:** abertura pelo próprio aplicativo, sem exibir opções de emulador.
- **Controles físicos:** navegação por direcional e botões, com feedback visual de foco.
- **Experiência em tela grande:** interface em paisagem e suporte pensado para uso com Android/DeX.
- **Atualizações:** verificação de novas versões publicadas no GitHub Releases, com instalação confirmada pelo Android.

> A compatibilidade de cada jogo depende do aplicativo/emulador instalado, da versão dele e do suporte que oferece ao formato do arquivo.

## Instalação

1. Abra a seção **Releases** deste repositório.
2. Baixe o APK da versão desejada.
3. Abra o arquivo no Android e confirme a instalação.
4. Para atualizar, use a opção de atualização nas configurações do Switch ou instale o APK assinado por cima da versão existente.

O APK oficial é assinado com a mesma chave de release entre versões. Não desinstale o aplicativo para atualizar; se o Android indicar conflito de assinatura, interrompa a instalação e informe o problema.

## Requisitos

- Android 8.0 (API 26) ou superior.
- Permissão para instalar atualizações quando o instalador do Android solicitar.
- Os emuladores e aplicativos de jogos devem ser instalados separadamente pelo usuário.

## Desenvolvimento

| Componente | Tecnologia |
|---|---|
| Linguagem | Kotlin |
| Interface | Jetpack Compose |
| Build | Gradle 8.9 |
| Java | 17 |
| Android compile SDK | 35 |
| Identificador | `com.qplay.launcher` |

### Compilar localmente

Na raiz do projeto:

```bash
gradle --no-daemon assembleDebug
```

Para gerar um APK Release assinado, configure os segredos de assinatura do repositório e utilize o workflow **QPlay Publicar atualização** por meio de uma tag no formato `vX.Y.Z`.

## Segurança e assinatura

A chave privada e as senhas de assinatura não ficam no código-fonte. O GitHub Actions recebe esses dados por meio de **GitHub Actions Secrets** e assina o APK durante a compilação.

## Suporte

Ao relatar um problema, informe:
- versão do Switch;
- versão do Android e dispositivo;
- formato do jogo (`.NSP`, `.XCI`, `.NUP` ou Android nativo);
- nome e versão do emulador/app escolhido;
- passos para reproduzir o problema.

---

*Projeto independente. Switch é uma interface de biblioteca/launcher; os jogos e emuladores são fornecidos e licenciados separadamente por seus respectivos desenvolvedores.*
