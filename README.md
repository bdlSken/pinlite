# PinLite

Client Android nativo, ultra-leggero e privo di bloatware per **Pinterest**, scritto in Kotlin 100% e Jetpack Compose.

## Caratteristiche principali (v1.0.0)
- **Ricerca veloce e paginata:** avvio pulito senza feed algoritmico, griglia masonry (`LazyVerticalStaggeredGrid` a 2 o 3 colonne) e filtro automatico di annunci/video per mostrare solo immagini statiche.
- **Sessione sicura Guest-first:** ricerca immediata o login opzionale via `WebView` e import manuale cookie, cifrati tramite **Android Keystore (`AES/GCM/NoPadding`) + DataStore**.
- **Dettaglio Pin HD:** viewer fullscreen con pinch-to-zoom, salvataggio in Galleria (`MediaStore` → `Pictures/PinLite`), apertura sorgente, condivisione e sezione **Pin simili**.
- **Bookmark offline & FTS4:** salvataggio istantaneo su SQLite (**SQLDelight**) con collezioni, note/tag, ricerca full-text **SQLite FTS4** ed export/import JSON tramite Storage Access Framework (SAF).
- **Deep-link & Condivisione:** apertura diretta di link `pinterest.com/pin/*`, `pin.it/*` e testo condiviso (`ACTION_SEND`).

## Stack Tecnico
- Kotlin `2.1.20` · Jetpack Compose (Material 3 Dynamic Color) · Navigation Compose `2.8.9`
- OkHttp `4.12.0` · Kotlinx Serialization `1.8.0` · Coil 3 (`3.1.0`)
- SQLDelight `2.0.2` (FTS4) · DataStore Preferences `1.1.4` · R8 + Resource Shrinking (`minSdk = 26`, `targetSdk = 35`)

## Build Locale
```powershell
# Unit test + build Debug
.\gradlew.bat testDebugUnitTest assembleDebug

# Generazione keystore release personale (non tracciato in Git)
.\scripts\generate-release-keystore.ps1

# Build Release firmata e ottimizzata con R8
.\gradlew.bat assembleRelease
```
