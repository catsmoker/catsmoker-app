<p align="center">
  <img src="https://capsule-render.vercel.app/api?type=waving&color=0:050505,50:ef233c,100:ff6b35&height=240&section=header&text=CATSMOKER&fontSize=64&fontColor=ffffff&fontAlignY=35&desc=Herramientas%20de%20juegos%20para%20Android&descAlignY=58&animation=twinkling&stroke=ff6b35&strokeWidth=2" alt="Banner de CatSmoker" width="100%" />
</p>

<div align="center">

**Herramientas de Android para optimizar el rendimiento de los juegos, medirlo y ajustar el dispositivo con precisión.**

[![Stars](https://img.shields.io/github/stars/catsmoker/catsmoker-app?style=flat-square&logo=github)](https://github.com/catsmoker/catsmoker-app/stargazers)
[![Forks](https://img.shields.io/github/forks/catsmoker/catsmoker-app?style=flat-square&logo=github)](https://github.com/catsmoker/catsmoker-app/network/members)
[![Issues](https://img.shields.io/github/issues/catsmoker/catsmoker-app?style=flat-square&logo=github)](https://github.com/catsmoker/catsmoker-app/issues)
[![Last Commit](https://img.shields.io/github/last-commit/catsmoker/catsmoker-app?style=flat-square&logo=git)](https://github.com/catsmoker/catsmoker-app/commits/main)
[![Release](https://img.shields.io/github/v/release/catsmoker/catsmoker-app?style=flat-square&label=versión)](https://github.com/catsmoker/catsmoker-app/releases)
[![License](https://img.shields.io/badge/license-CC%20BY--NC--SA%204.0-0ea5e9?style=flat-square&logo=creativecommons)](LICENSE)

[![Android](https://img.shields.io/badge/Android-8.1%2B-3DDC84?style=flat-square&logo=android&logoColor=white)](https://www.android.com/)
[![Kotlin](https://img.shields.io/badge/Kotlin-2.5%2B-7F52FF?style=flat-square&logo=kotlin&logoColor=white)](https://kotlinlang.org/)
[![Compose](https://img.shields.io/badge/interfaz-Jetpack%20Compose-4285F4?style=flat-square&logo=jetpackcompose)](https://developer.android.com/compose)
[![Gradle](https://img.shields.io/badge/compilación-Gradle-02303A?style=flat-square&logo=gradle)](https://gradle.org/)
[![Shizuku](https://img.shields.io/badge/acceso-Shizuku-2E7D32?style=flat-square)](https://shizuku.rikka.app/)
![Módulo Xposed](https://img.shields.io/badge/módulo-Xposed-8E44AD?style=flat-square)

[![Discord](https://img.shields.io/badge/Discord-comunidad-5865F2?style=flat-square&logo=discord)](https://discord.com/invite/HQC5BwcXtS)
[![Telegram](https://img.shields.io/badge/Telegram-chat-26A5E4?style=flat-square&logo=telegram)](https://t.me/CATSM0KER)
[![PayPal](https://img.shields.io/badge/apoyar-PayPal-00457C?style=flat-square&logo=paypal)](https://www.paypal.me/catsmoker)

[![Typing SVG](https://readme-typing-svg.demolab.com?font=Fira+Code&size=20&duration=2800&pause=900&color=0EA5E9&center=true&vCenter=true&width=620&lines=Optimiza+tu+juego.+Mide+tu+dispositivo.;Herramientas+Android+para+sesiones+de+juego+exigentes.)](https://github.com/catsmoker/catsmoker-app)

<a href="https://github.com/catsmoker/catsmoker-app/releases">
  <img src="docs/assets/download-on-github.svg" height="64" alt="Descargar versión completa"/>
</a>
<a href="https://play.google.com/store/apps/details?id=com.catsmoker.app">
  <img src="docs/assets/get-it-on-google-play.png" height="64" alt="Google Play"/>
</a>

[Informar de un problema](https://github.com/catsmoker/catsmoker-app/issues) · [Sitio web](https://catsmoker.is-a.dev)

[English](README.md) · [العربية](README.ar.md) · **Español** · [中文](README.zh-CN.md) · [日本語](README.ja.md) · [Português](README.pt-BR.md)

</div>

---

## Acerca del proyecto

**CatSmoker** es un conjunto de herramientas para juegos de Android diseñado para optimizar los juegos compatibles, desbloquear opciones de configuración adicionales y supervisar el rendimiento del dispositivo.

## Funciones

- **Optimización:** suplantación de identidad del dispositivo (completa), configuración de FPS, controles de resolución/DPI, frecuencia de actualización y compilación de apps.
- **Herramientas para juegos:** superposición de FPS/rendimiento, supervisión de CPU y RAM, medición de temperatura y consumo de energía, mira de apuntado con diseñador y precarga de caché.
- **Audio:** refuerzo de volumen y ecualizador, mezclador de audio por app y enrutamiento dividido, controles de códec Bluetooth (según el dispositivo).
- **Personalización:** ajustes guardados por juego, DNS para juegos, editor de configuración y archivos del juego, y Ahorro de datos (Play) / firewall local (completa).
- **Sistema:** integración con root y Shizuku, centro de permisos, diagnósticos, registros del sistema y limpieza de mantenimiento.
- **Biblioteca de juegos:** descubrir, iniciar, compilar y administrar los juegos instalados.
- **Automatización:** preparación y restauración con un solo broadcast para Tasker, MacroDroid y ADB.

## Descarga e instalación

Elige **una sola versión** según tus necesidades. Ambas versiones pertenecen al mismo proyecto, pero ofrecen distintas funciones y requisitos de instalación.

<details>
<summary><strong>Versión completa de GitHub — Edición completa</strong></summary>

**Recomendada para quienes desean todas las funciones disponibles.**

<a href="https://github.com/catsmoker/catsmoker-app/releases">
  <img src="docs/assets/download-on-github.svg" height="64" alt="Descargar versión completa"/>
</a>

**Incluye:**
- Todas las funciones disponibles de juegos y optimización.
- Suplantación de identidad del dispositivo e integración con Xposed.
- Compatibilidad con módulos de Magisk.
- Compatibilidad con Shizuku y métodos manuales de acceso a archivos.
- Actualizador de versiones de GitHub.

### Instalación

**Opción A — Dispositivos con acceso root (Xposed)**

Requisitos: Magisk, APatch o KernelSU.

1. Instala y activa una sola implementación de Zygisk:
   - [ZygiskNext](https://github.com/LSPosed/ZygiskNext/releases)
   - [NeoZygisk](https://github.com/JingMatrix/NeoZygisk/releases)
   - [ReZygisk](https://github.com/PerformanC/ReZygisk)
2. Instala una sola implementación de Xposed:
   - **Recomendado:** [Vector](https://github.com/JingMatrix/Vector/releases)
   - Alternativa: [LSPosed](https://github.com/LSPosed/LSPosed)
3. Reinicia el dispositivo.
4. Instala CatSmoker y concede acceso root.
5. Abre tu gestor de Xposed, activa el módulo CatSmoker y selecciona los juegos de destino.
6. Fuerza la detención de los juegos seleccionados y vuelve a iniciarlos.

**Importante:** utiliza una sola implementación de Zygisk y una sola implementación de Xposed.

**Opción B — Dispositivos sin root (Shizuku)**

1. Instala [Shizuku Next](https://github.com/ShizukuNext/ShizukuNext) o la [versión oficial de Shizuku](https://play.google.com/store/apps/details?id=moe.shizuku.privileged.api).
2. Inicia Shizuku mediante la depuración inalámbrica o ADB.
3. Instala CatSmoker y concede el permiso de Shizuku.
4. Selecciona tu juego y utiliza las herramientas disponibles que funcionan mediante Shizuku.

Algunas operaciones con archivos pueden requerir permisos adicionales mediante el selector de archivos de Android o un administrador de archivos como ZArchiver.

</details>

<details>
<summary><strong>Versión de Google Play — Edición sin root</strong></summary>

**Diseñada para quienes prefieren instalar la aplicación desde Google Play sin acceso root.**

<a href="https://play.google.com/store/apps/details?id=com.catsmoker.app">
  <img src="docs/assets/get-it-on-google-play.png" height="64" alt="Google Play"/>
</a>

**Diferencias:**
- No requiere root ni Xposed.
- No incluye suplantación de identidad del dispositivo, generación de módulos Magisk ni actualización automática desde GitHub.
- Utiliza AdMob en lugar de Start.io.
- Algunas funciones avanzadas siguen necesitando permisos específicos o requisitos de compatibilidad.

### Instalar desde Google Play

La versión de Google Play ya está disponible.

1. Abre [Google Play](https://play.google.com/store/apps/details?id=com.catsmoker.app).
2. Instala CatSmoker.

</details>

> **¿No sabes qué versión elegir?** Elige la versión completa de GitHub si quieres las funciones avanzadas que requieren root. Elige Google Play si prefieres la distribución estándar sin root.

## Juegos compatibles

CatSmoker es compatible con más de 50 juegos, entre ellos:

- PUBG Mobile (todas las variantes compatibles).
- Genshin Impact.
- Honkai: Star Rail.
- Wuthering Waves.
- GRID Autosport.
- Y muchos más.

Solicita la inclusión de un juego mediante [GitHub Issues](https://github.com/catsmoker/catsmoker-app/issues), [Discord](https://discord.com/invite/HQC5BwcXtS) o [Telegram](https://t.me/CATSM0KER).

## Compatibilidad

- **Versión mínima de Android:** 8.1 (API 27).
- **Con root:** Magisk, APatch o KernelSU con una configuración compatible de Zygisk/framework.
- **Sin root:** Shizuku o métodos manuales de acceso compatibles.

Entre los dispositivos probados se encuentran:

- POCO X3 NFC
- Nothing Phone (2a)
- Xiaomi Redmi Note 14
- Lenovo Legion Tab
- Realme 9 Pro Plus

## Compilar desde el código fuente

Requisitos: Android Studio, JDK 21 (el daemon de Gradle usa JDK 21; el bytecode apunta a Java 17), Android SDK 37.2, NDK `28.2.13676358` y un `app/google-services.json` local.

```bash
bash ./gradlew :app:assembleFullDebug :app:assemblePlaystoreDebug
```

En la rama `main` se mantienen dos variantes de Gradle:

| Variante | Tarea de compilación |
|---|---|
| GitHub completa | `:app:assembleFullRelease` |
| Google Play | `:app:assemblePlaystoreRelease` |

Consulta la [guía de compilación](docs/BUILD.md) para versiones, firma, IDs de anuncios y pruebas, y el [flujo de trabajo de las variantes](docs/FLAVOR_WORKFLOW.md) para los límites entre variantes.

## Documentación

| Guía | Contenido |
|---|---|
| [Compilar desde el código fuente](docs/BUILD.md) | Requisitos, versiones, compilación, firma, IDs de anuncios, pruebas y verificaciones de publicación |
| [Flujo de trabajo de las variantes](docs/FLAVOR_WORKFLOW.md) | Límites `full`/`playstore`, conjuntos de código y auditoría de publicación |
| [Descripción de la arquitectura](docs/ARCHITECTURE.md) | Estructura del código, inicio, navegación, inyección de dependencias, modelo de privilegios, flujo de Gaming Mode, telemetría y localización |
| [Privacidad y permisos](docs/PRIVACY_AND_PERMISSIONS.md) | Datos locales, consentimientos, permisos del manifiesto, registros y uso compartido, anuncios/analítica/facturación y copias de seguridad |
| [Automatización de juegos](docs/GAME_AUTOMATION.md) | Token de automatización, contrato de Intent, configuración de Tasker/MacroDroid/ADB y control de frecuencia de actualización |
| [Espacio de trabajo de Gaming Tools](docs/GAMING_WORKSPACE.md) | Diseño del espacio de trabajo, secciones de herramientas, matriz de permisos/capacidades y notas de laboratorio |

## Privacidad

- **Prioridad local:** los ajustes, perfiles, copias de seguridad y registros permanecen en tu dispositivo.
- No hay sistema de cuentas ni servidor backend gestionado por el proyecto.
- Los registros y las grabaciones solo salen de tu dispositivo cuando decides compartirlos.
- La comprobación de actualizaciones utiliza la API pública de versiones de GitHub.
- La versión completa utiliza anuncios de Start.io. La versión de Google Play utiliza anuncios de AdMob.

Lee la Política de privacidad y los Términos completos dentro de la aplicación, en **Acerca de → Legal**. Consulta [Privacidad y permisos](docs/PRIVACY_AND_PERMISSIONS.md) para ver cómo se implementan estos puntos.

## Aviso legal

Modificar archivos de juegos o suplantar la identidad del dispositivo puede infringir las condiciones de servicio de determinados juegos. Utiliza CatSmoker de forma responsable. Los desarrolladores no se hacen responsables de bloqueos de cuentas, problemas de hardware ni bucles de reinicio.

## Licencia

Publicado bajo la [Licencia Creative Commons Atribución-NoComercial-CompartirIgual 4.0 Internacional](https://creativecommons.org/licenses/by-nc-sa/4.0/).

[![CC BY-NC-SA](https://mirrors.creativecommons.org/presskit/buttons/88x31/svg/by-nc-sa.svg)](LICENSE)

## Apoya el proyecto

- [Donar mediante PayPal](https://www.paypal.me/catsmoker)
- [Problemas en GitHub](https://github.com/catsmoker/catsmoker-app/issues)
- [Comunidad de Discord](https://discord.com/invite/HQC5BwcXtS)
- [Comunidad de Telegram](https://t.me/CATSM0KER)

---

## Historial de estrellas

<p align="center">
  <a href="https://www.star-history.com/#catsmoker/catsmoker-app&type=date">
    <picture>
      <source media="(prefers-color-scheme: dark)" srcset="https://api.star-history.com/svg?repos=catsmoker/catsmoker-app&type=date&theme=dark"/>
      <source media="(prefers-color-scheme: light)" srcset="https://api.star-history.com/svg?repos=catsmoker/catsmoker-app&type=date"/>
      <img alt="Historial de estrellas de CatSmoker" src="https://api.star-history.com/svg?repos=catsmoker/catsmoker-app&type=date" width="100%"/>
    </picture>
  </a>
</p>
