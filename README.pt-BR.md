<p align="center">
  <img src="https://capsule-render.vercel.app/api?type=waving&color=0:050505,50:ef233c,100:ff6b35&height=240&section=header&text=CATSMOKER&fontSize=64&fontColor=ffffff&fontAlignY=35&desc=Android%20Gaming%20Toolkit&descAlignY=58&animation=twinkling&stroke=ff6b35&strokeWidth=2" alt="Banner do CatSmoker" width="100%" />
</p>

<div align="center">

**Ferramentas de Android para ajuste de desempenho, telemetria e precisão em jogos.**

[![Stars](https://img.shields.io/github/stars/catsmoker/catsmoker-app?style=flat-square&logo=github)](https://github.com/catsmoker/catsmoker-app/stargazers)
[![Forks](https://img.shields.io/github/forks/catsmoker/catsmoker-app?style=flat-square&logo=github)](https://github.com/catsmoker/catsmoker-app/network/members)
[![Issues](https://img.shields.io/github/issues/catsmoker/catsmoker-app?style=flat-square&logo=github)](https://github.com/catsmoker/catsmoker-app/issues)
[![Last Commit](https://img.shields.io/github/last-commit/catsmoker/catsmoker-app?style=flat-square&logo=git)](https://github.com/catsmoker/catsmoker-app/commits/main)
[![Release](https://img.shields.io/github/v/release/catsmoker/catsmoker-app?style=flat-square&label=versão)](https://github.com/catsmoker/catsmoker-app/releases)
[![License](https://img.shields.io/badge/license-CC%20BY--NC--SA%204.0-0ea5e9?style=flat-square&logo=creativecommons)](LICENSE)

[![Android](https://img.shields.io/badge/Android-8.1%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://www.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5%2B-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose](https://img.shields.io/badge/UI-Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose)](https://developer.android.com/compose)
[![Gradle](https://img.shields.io/badge/Build-Gradle-02303A?style=flat-square&logo=gradle)](https://gradle.org/)
[![Shizuku](https://img.shields.io/badge/Acesso-Shizuku-2E7D32?style=flat-square)](https://shizuku.rikka.app/)
![Módulo Xposed](https://img.shields.io/badge/Módulo-Xposed-8E44AD?style=flat-square)

[![Discord](https://img.shields.io/badge/Discord-Comunidade-5865F2?style=flat-square&logo=discord)](https://discord.com/invite/HQC5BwcXtS)
[![Telegram](https://img.shields.io/badge/Telegram-Chat-26A5E4?style=flat-square&logo=telegram)](https://t.me/CATSM0KER)
[![PayPal](https://img.shields.io/badge/Apoio-PayPal-00457C?style=flat-square&logo=paypal)](https://www.paypal.me/catsmoker)

[![Typing SVG](https://readme-typing-svg.demolab.com?font=Fira+Code&size=20&duration=2800&pause=900&color=0EA5E9&center=true&vCenter=true&width=620&lines=Otimize+seu+jogo.+Meça+seu+dispositivo.;Ferramentas+Android+para+sessões+de+jogo+exigentes.)](https://github.com/catsmoker/catsmoker-app)

<a href="https://github.com/catsmoker/catsmoker-app/releases">
  <img src="docs/assets/download-on-github.svg" height="64" alt="Baixar versão completa"/>
</a>
<a href="https://play.google.com/store/apps/details?id=com.catsmoker.app">
  <img src="docs/assets/get-it-on-google-play.png" height="64" alt="Google Play"/>
</a>

[Relatar problema](https://github.com/catsmoker/catsmoker-app/issues) · [Site](https://catsmoker.is-a.dev)

[English](README.md) · [العربية](README.ar.md) · [Español](README.es.md) · [中文](README.zh-CN.md) · [日本語](README.ja.md) · **Português**

</div>

---

## Sobre

**CatSmoker** é um conjunto de ferramentas para jogos Android projetado para otimizar jogos compatíveis, desbloquear opções de configuração adicionais e monitorar o desempenho do dispositivo.

## Recursos

| Categoria | Recursos |
|---|---|
| **Otimização** | Spoofing de dispositivo (Completa), configurações de FPS, controles de resolução/DPI, taxa de atualização, compilação de apps |
| **Ferramentas para Jogos** | Overlay de FPS/desempenho, monitoramento de CPU/RAM, telemetria de temperatura e energia, crosshair com designer, pré-carregamento de cache |
| **Áudio** | Reforço de volume e equalizador, mixer de áudio por app e roteamento dividido, controles de codec Bluetooth (depende do dispositivo) |
| **Personalização** | Ajustes salvos por jogo, DNS para jogos, editor de configuração/arquivos do jogo, Economia de dados (Play) / firewall local (Completa) |
| **Sistema** | Integração Root/Shizuku, central de permissões, diagnósticos, logs do sistema, limpeza de manutenção |
| **Biblioteca de Jogos** | Descobrir, iniciar, compilar e gerenciar jogos instalados |
| **Automação** | Preparação/restauração por um único broadcast para Tasker, MacroDroid e ADB |

## Download e Instalação

Escolha **uma versão** conforme suas necessidades. Ambas pertencem ao mesmo projeto, mas oferecem diferentes capacidades e requisitos de instalação.

<details>
<summary><strong>Versão Completa do GitHub — Edição Completa</strong></summary>

**Recomendada para quem deseja todos os recursos disponíveis.**

<a href="https://github.com/catsmoker/catsmoker-app/releases">
  <img src="docs/assets/download-on-github.svg" height="64" alt="Baixar versão completa"/>
</a>

**Inclui:**
- Todos os recursos disponíveis de jogos e otimização.
- Spoofing de dispositivo e integração com Xposed.
- Suporte a módulos Magisk.
- Fluxos de trabalho com Shizuku e acesso manual a arquivos.
- Atualizador de versões do GitHub.

### Instalação

**Opção A — Dispositivos com Root (Xposed)**

Pré-requisitos: Magisk, APatch ou KernelSU.

1. Instale e ative **uma única** implementação de Zygisk:
   - [ZygiskNext](https://github.com/LSPosed/ZygiskNext/releases)
   - [NeoZygisk](https://github.com/JingMatrix/NeoZygisk/releases)
   - [ReZygisk](https://github.com/PerformanC/ReZygisk)
2. Instale **uma única** implementação do Xposed:
   - **Recomendado:** [Vector](https://github.com/JingMatrix/Vector/releases)
   - Alternativa: [LSPosed](https://github.com/LSPosed/LSPosed)
3. Reinicie o dispositivo.
4. Instale o CatSmoker e conceda acesso root.
5. Abra seu gerenciador do Xposed, ative o módulo CatSmoker e selecione seus jogos alvo.
6. Force a parada dos jogos selecionados e reinicie-os.

**Importante:** Use apenas uma implementação do Zygisk e uma do Xposed.

**Opção B — Dispositivos sem Root (Shizuku)**

1. Instale o [Shizuku Next](https://github.com/ShizukuNext/ShizukuNext) ou o [Shizuku oficial](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api).
2. Inicie o Shizuku usando Depuração Sem Fio ou ADB.
3. Instale o CatSmoker e conceda permissão do Shizuku.
4. Selecione seu jogo e use as ferramentas disponíveis que funcionam via Shizuku.

Algumas operações de arquivo podem exigir acesso adicional via SAF ou um gerenciador de arquivos como o ZArchiver.

</details>

<details>
<summary><strong>Versão do Google Play — Edição sem Root</strong></summary>

**Projetada para quem prefere instalar pela Google Play sem root.**

<a href="https://play.google.com/store/apps/details?id=com.catsmoker.app">
  <img src="docs/assets/get-it-on-google-play.png" height="64" alt="Google Play"/>
</a>

**Diferenças:**
- Não requer root nem Xposed.
- Não inclui spoofing de dispositivo, geração de módulos Magisk nem autoatualização do GitHub.
- Usa AdMob em vez de Start.io.
- Alguns recursos avançados mantêm requisitos individuais de permissão ou compatibilidade.

### Instalar pela Google Play

A versão da Google Play já está disponível.

1. Abra a [Google Play](https://play.google.com/store/apps/details?id=com.catsmoker.app).
2. Instale o CatSmoker.

</details>

> **Não sabe qual versão escolher?** Escolha a versão completa do GitHub se quiser recursos avançados de root. Escolha a Google Play se preferir a distribuição padrão sem root.

## Jogos Compatíveis

O CatSmoker é compatível com 50+ jogos, incluindo:

- PUBG Mobile (todas as variantes compatíveis)
- Genshin Impact
- Honkai: Star Rail
- Wuthering Waves
- GRID Autosport
- E muitos outros.

Solicite a inclusão de um jogo via [GitHub Issues](https://github.com/catsmoker/catsmoker-app/issues), [Discord](https://discord.com/invite/HQC5BwcXtS) ou [Telegram](https://t.me/CATSM0KER).

## Compatibilidade

- **Android mínimo:** 8.1 (API 27).
- **Com Root:** Magisk, APatch ou KernelSU com configuração compatível de Zygisk/framework.
- **Sem Root:** Shizuku ou métodos de acesso manual compatíveis.

Dispositivos testados incluem:

- POCO X3 NFC
- Nothing Phone (2a)
- Xiaomi Redmi Note 14
- Lenovo Legion Tab
- Realme 9 Pro Plus

## Compilar a partir do Código Fonte

Requisitos: Android Studio, JDK 21 (o daemon do Gradle usa JDK 21; o bytecode tem alvo Java 17), Android SDK 37.2, NDK `28.2.13676358` e um `app/google-services.json` local.

```bash
bash ./gradlew :app:assembleFullDebug :app:assemblePlaystoreDebug
```

Duas variantes Gradle são mantidas na branch `main`:

| Variante | Tarefa de Build |
|---|---|
| GitHub Completa | `:app:assembleFullRelease` |
| Google Play | `:app:assemblePlaystoreRelease` |

Consulte o [guia de compilação](docs/BUILD.md) para versões, assinatura, IDs de anúncios e testes, e o [fluxo de trabalho das variantes](docs/FLAVOR_WORKFLOW.md) para os limites entre variantes.

## Documentação

| Guia | Conteúdo |
|---|---|
| [Compilar a partir do Código Fonte](docs/BUILD.md) | Requisitos, versões, comandos de build, assinatura, IDs de anúncios, testes e verificações de release |
| [Fluxo de trabalho das variantes](docs/FLAVOR_WORKFLOW.md) | Limites `full`/`playstore`, source sets e auditoria de release |
| [Visão geral da arquitetura](docs/ARCHITECTURE.md) | Estrutura do código, inicialização, navegação, injeção de dependências, modelo de privilégios, fluxo do Gaming Mode, telemetria e localização |
| [Privacidade e permissões](docs/PRIVACY_AND_PERMISSIONS.md) | Dados locais, consentimentos, permissões do manifesto, logs e compartilhamento, anúncios/análise/cobrança e backups |
| [Automação de jogos](docs/GAME_AUTOMATION.md) | Token de automação, contrato de Intent, configuração Tasker/MacroDroid/ADB e controle de taxa de atualização |
| [Workspace Gaming Tools](docs/GAMING_WORKSPACE.md) | Layout do workspace, seções de ferramentas, matriz de privilégios/capacidades e notas de laboratório |

## Privacidade

- **Local-first:** configurações, perfis, backups e logs ficam no seu dispositivo.
- Não há sistema de contas nem backend operado pelo projeto.
- Logs de diagnóstico saem do dispositivo apenas quando compartilhados explicitamente; o app não grava áudio, vídeo ou tela.
- Verificações de atualização usam a API pública do GitHub Releases.
- Versão completa: anúncios Start.io. Versão Google Play: anúncios AdMob.

Leia a Política de Privacidade e Termos completos dentro do app em **Sobre → Legal**. Consulte [Privacidade e permissões](docs/PRIVACY_AND_PERMISSIONS.md) para os detalhes de implementação.

## Aviso Legal

Modificar arquivos de jogos ou fazer spoofing da identidade do dispositivo pode violar os Termos de Serviço de jogos individuais. Use o CatSmoker com responsabilidade. Os desenvolvedores não se responsabilizam por bans de conta, problemas de hardware ou bootloops.

## Licença

Licenciado sob a [Licença Creative Commons Atribuição-NãoComercial-CompartilhaIgual 4.0 Internacional](https://creativecommons.org/licenses/by-nc-sa/4.0/).

[![CC BY-NC-SA](https://mirrors.creativecommons.org/presskit/buttons/88x31/svg/by-nc-sa.svg)](LICENSE)

## Apoie o Projeto

- [Doar via PayPal](https://www.paypal.me/catsmoker)
- [GitHub Issues](https://github.com/catsmoker/catsmoker-app/issues)
- [Comunidade Discord](https://discord.com/invite/HQC5BwcXtS)
- [Comunidade Telegram](https://t.me/CATSM0KER)

---

## Star History

<p align="center">
  <a href="https://www.star-history.com/#catsmoker/catsmoker-app&type=date">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=catsmoker/catsmoker-app&type=date&theme=dark"/>
      <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=catsmoker/catsmoker-app&type=date"/>
      <img alt="Star History do CatSmoker" src="https://api.star-history.com/svg?repos=catsmoker/catsmoker-app&type=date" width="100%"/>
    </picture>
  </a>
</p>
