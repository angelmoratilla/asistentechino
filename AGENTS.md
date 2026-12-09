# AGENTS.md — Memoria del proyecto «Asistente Chino»

> Lee esto antes de tocar nada: aquí está el qué, el cómo y — lo más valioso —
> los trucos y trampas descubiertos probando en el móvil real.

## Qué es

App Android para **transcribir en vivo lo que dice el profesor en una clase de chino**,
con pinyin tonal, historial por clases, grabación de audio reescuchable y cambio de
idioma al vuelo (中/繁/Español). Uso personal del dueño del móvil (alumno de chino en
España). UI en español. Todo gratis, sin API keys.

- **Paquete**: `com.babelong.asistentechino` (el usuario quiere paquetes de su dominio
  `babelong.com`, escritos en orden inverso convencional).
- **Stack**: Kotlin 2.0.21 + Jetpack Compose (Material 3), minSdk 26, target/compile 35,
  AGP 8.7.3, Gradle 8.9. Se compila siempre como **debug** (al usuario no le importa la
  release firmada por ahora).

## Entorno de este equipo (importante)

- **Git/GitHub**: remoto `origin` = `git@github.com:angelmoratilla/asistentechino.git`
  (ramas `main` = v1 congelada y `develop` = trabajo en curso; identidad local del repo:
  Angel Moratilla `<angelmoratilla@gmail.com>`). Este proyecto es PERSONAL: cambiar a la
  clave personal antes de push (`~/.ssh/scriptSSHangelmoratilla.sh`) y devolver la de
  trabajo después (`~/.ssh/scriptSSHamoratilla.sh`).
  `.zcode/` está excluido en `.gitignore` (planes internos de la herramienta).
  El modelo offline transducer (153 MB) NO está en el repo: `scripts/descargar_modelo.sh`.

- Proyecto: `/home/angel/almacen/trabajo/ZAI/asistenteChino` (`almacen` es symlink a `/media/almacen`).
- **JDK 17**: `~/tools/jdk17` (Temurin, descargado a mano; el Java del sistema es 11 y NO sirve).
- **Gradle 8.9**: `~/tools/gradle89/gradle-8.9/bin/gradle` (el wrapper del proyecto ya funciona).
- **Android SDK**: `~/Android/Sdk` (licencias aceptadas; plataforma 35 instalada a mano).
- **adb**: `~/Android/Sdk/platform-tools/adb`.
- **Móvil de pruebas**: Xiaomi 15 Ultra (2506BPN68G, HyperOS/Android 15, pantalla
  1280x2772) conectado por USB con depuración.

### Comandos

```bash
# ANTES de compilar la APK con el motor offline: el modelo transducer de junio
# (160 MB) NO está en el repo (GitHub limita a 100 MB). Descargarlo una vez:
./scripts/descargar_modelo.sh

# compilar + tests (SIEMPRE con JAVA_HOME; si filtras la salida con grep/pipe,
# verifica tú el exit code — ya nos ha pasado instalar una APK vieja por esto)
JAVA_HOME=/home/angel/tools/jdk17 ANDROID_HOME=/home/angel/Android/Sdk ./gradlew assembleDebug testDebugUnitTest

# instalar y lanzar en el móvil
~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
~/Android/Sdk/platform-tools/adb shell am start -n com.babelong.asistentechino/.MainActivity
```

La APK entregable se copia a `apk/AsistenteChino-v1.0-debug.apk`.

### ⚠️ Protocolo de pruebas de sonido (preferencia del usuario)

El usuario escucha MÚSICA mientras el agente trabaja. **AVISAR SIEMPRE antes de
reproducir sonido** (TTS por los altavoces del PC) para que pare la música, por dos
motivos: 1) no interferir con su música, y 2) el micro del móvil capta los altavoces
del PC — la música arruinaría la prueba de transcripción. Además, iniciar sesiones
con el motor de Google silencia la música del móvil (mute anti-pitidos).

### Probar reconocimiento sin hablar (TTS por los altavoces del PC)

```bash
# frase china ~11 s (la URL es el TTS no oficial de Google Translate, va bien)
curl -s -A "Mozilla/5.0" -o /tmp/frase.mp3 "https://translate.google.com/translate_tts?ie=UTF-8&q=<urlencoded>&tl=zh-CN&client=tw-ob"
mpv --really-quiet --volume=100 /tmp/frase.mp3   # el móvil escucha por el micro
# logs del motor: adb logcat -s SpeechEngine ClassController
```

### Automatización de UI en el móvil (lecciones aprendidas)

- **NUNCA reutilices coordenadas de toques antiguas**: el layout cambia con el estado.
  Siempre `adb shell uiautomator dump /sdcard/ui.xml` → extraer bounds → tap, todo en el
  mismo comando, y verificar el efecto en `logcat -s SpeechEngine ClassController`.
- Mi estimación visual de capturas es poco fiable: fiarse de uiautomator, no del ojo.
- `adb shell input text` pasa por el teclado chino del móvil: convierte letras en hanzi
  (escribió "C拉瑟" en vez de "Clase"). Sirve para ASCII sencillo; para chino, mejor no.
- Las prefs **string se guardan como contenido de texto** (`<string name="x">valor</string>`),
  NO con `value=`: grepear `value=` da falsos negativos. Además `apply()` es asíncrono:
  espera o haz force-stop antes de leer el fichero.
- Para tocar switches/chips del sheet: buscar por texto/content-desc en el dump.

## Arquitectura

```
app/src/main/java/com/babelong/asistentechino/
├── MainActivity.kt            # NavHost: live / history / detail/{id}; tema según ajustes
├── ClassController.kt         # ⭐ cerebro en el proceso (singleton): posee los motores,
│                              #   la grabación, el autoguardado, el reloj y el monitor
│                              #   de inanición. La clase SOBREVIVE a la UI.
├── ClassService.kt            # Servicio en primer plano tipo micrófono + notificación con «Parar»
├── MainViewModel.kt           # Capa fina sobre ClassController; ajustes; reversión de idioma/motor
├── AppGraph.kt                # Contenedor mínimo (sessions, settings) + init de ClassController
├── speech/
│   ├── SpeechEngine.kt        # Interfaz + EngineState/FinalSegment/RecognitionConfig
│   ├── GoogleSpeechEngine.kt  # SpeechRecognizer con reinicio continuo, watchdog, mute, backoff.
│   │                          #   Flag onDevice=true → createOnDeviceSpeechRecognizer (API 31+)
│   └── SpeechEngineFactory.kt # Enum de motores + prefValue ("online"/"ondevice"); v2 añade Vosk/cloud
├── pinyin/PinyinConverter.kt  # pinyin4j con tonos + fixThirdTone + toneOf() para colores
├── data/
│   ├── Session.kt             # TranscriptLine (mm:ss) + Session (+título, +audioFile)
│   ├── SessionRepository.kt   # Ficheros clases/*.txt (+ .m4a); setTitle; cleanOldAudio; parse puro
│   └── SettingsRepository.kt  # prefs: pinyin, fuente, pantalla, pitido, grabar, borrar-audio,
│                              #   tema, motor, pinyin-color, idioma
└── ui/
    ├── LiveScreen.kt          # Escucha en vivo + hoja de Ajustes (con verticalScroll!)
    ├── HistoryScreen.kt       # Historial + buscador
    ├── SessionDetailScreen.kt # Reproductor + título (✏️) + copiar/compartir/borrar
    ├── TranscriptList.kt      # Lista compartida; auto-scroll que respeta al lector;
    │                          #   líneas largas partidas; pinyin color
    ├── TextSplitter.kt        # split() puro para líneas largas (testeado)
    └── theme/Theme.kt         # Esquemas oscuro (defecto) y claro + colores de tono
```

**Formato de sesión** (`Android/data/com.babelong.asistentechino/files/clases/`):
`.txt` con cabecera `# AsistenteChino v1` / `# inicio=` / `# idioma=` / `# titulo=`,
líneas `mm:ss\ttexto`, pie `# fin=`; audio hermano `<mismo-nombre>.m4a`.

## ⚠️ Trampas descubiertas en el móvil real (no "optimizaciones": son el conocimiento)

1. **Parciales de Google intercalan VACÍOS**: el servicio emite `onPartial len=0` entre
   hipótesis. Hay que CONSERVAR el último parcial no vacío o el texto parpadea hasta
   desaparecer (fue el bug "no aparece nada hasta la pausa").
2. **Pitidos**: el chime suena en CADA `startListening` (cada reinicio) y según el
   dispositivo va por STREAM_MUSIC o STREAM_SYSTEM. Solución: silenciar ambos flujos
   TODA la sesión y despertarlos en stop() siempre (incondicional). El flag persistente
   `flujos_silenciados_por_sesion` + `GoogleSpeechEngine.restoreLatchedMute()` en
   `ClassController.init()` reparan el mute "pegado" si el proceso muere a mitad de clase.
3. **Cambiar de idioma/motor en vivo**: pausa de **400 ms** entre stop() y start() —
   reconectar inmediato = `ERROR_SERVER_DISCONNECTED` (11) en cascada.
4. **Errores de servidor** (4, 2, 11, 10, 1): recrear reconocedor + backoff largo (2-8 s,
   hasta 10 intentos). Otros: 6 intentos con 300 ms-2 s. Códigos nuevos mapeados en
   `errorMessage()` (11=desconectado, 12=idioma no soportado, 13=no disponible, 10=rate limit).
5. **Conflicto de micro en MIUI**: nuestra MediaRecorder (probar MIC y VOICE_RECOGNITION)
   AHOGA al reconocedor de Google recién reiniciado (le llega silencio; ni errores ni
   parciales). → **Monitor de inanición**: >45 s sin ningún callback ⇒ soltar la grabación,
   recrear el reconocedor y avisar (la transcripción es prioritaria). La convivencia real
   llegará con el motor offline v2 (un solo dueño del micro).
6. **Watchdog de vida**: sin `onReadyForSpeech` en 12 s ⇒ recrear. Un servicio de voz
   colgado se ve como "escucha sin resultados jamás". El proceso que hostea el
   RecognitionService es **com.google.android.tts** (Speech Services); `adb shell am
   force-stop com.google.android.tts` lo desatasca, pero la app ya se cura sola.
7. **On-device** (`createOnDeviceSpeechRecognizer`): en este móvil zh-CN da código 12
   (sin modelo offline). La app revierte sola a "online" avisando. Podría funcionar con
   es-ES u otros idiomas con modelo descargado.
8. **pinyin4j** genera 3er tono con breve (ĭ U+012D) en vez de carón (ǐ U+01D0):
   normalizado en `fixThirdTone`. También: polyfónicos → primera lectura.
8b. **Marcar importantes en vivo**: el offset en memoria tiene MILISEGUNDOS (13.847 ms)
   pero el reloj del fichero es de segundos (00:13 → 13.000). `applyImportantMark`
   compara a precisión de segundo (`offsetMs / 1000 * 1000`) o nunca cuadraría en vivo
   (los tests unitarios pasaban por usar valores alineados: añadir regresión 13_847).
9. **Sesión por delante del motor**: el audio se arranca y el offset temporal lo calcula
   ClassController con timestamps absolutos (los reinicios no descolocan la línea temporal).
10. En MIUI pedir la exención de optimización de batería (la app lo ofrece al escuchar);
    es clave para el FGS con pantalla apagada.

## Estado actual (08/11/2026, noche)

- **v1 completa + Fase 0 + frases importantes**: el usuario probó la app EN CLASE REAL
  ("funciona bastante bien") y pidió marcar frases. Implementado y VERIFICADO en el móvil
  de punta a punta: botón ★ (marca última frase) + estrella por línea + filtro «solo ⭐»
  en el detalle + export con prefijo ★; persistido como prefijo `★` en el .txt
  (`00:13\t★大家好…`), toggle idempotente, cabecera/pie intactos.
- Tests: 21 unitarios en verde (incluida regresión de precisión ms en applyImportantMark).
- **Fase 1 spike VERIFICADO en el móvil** (rama develop): motor offline sherpa-onnx
  v1.13.8 + modelo zipformer2-CTC-zh int8 (21 MB en assets) — parciales en vivo, frase
  final autoguardada, y grabación m4a simultánea en el mismo MIUI que ayer era imposible.
  Calidad vs Google en la misma frase TTS: idéntica salvo 第10页/第十页.
- **Bake-off de modelos en PC (08/11)** con el MISMO audio real (lectura del usuario,
  m4a del motor offline decodificado): CTC abril 26 MB → 75%, CTC junio 162 MB → 74%
  (¡6x más grande y NO mejora!), transducer junio int8 160 MB → 79% (mejor con
  homófonos y 我一起来…, pero 160 MB por 4 puntos no paga). **DECISIÓN: quedamos con
  el CTC de abril (26 MB)**; el techo 75-79% es la pronunciación sin LM — el profesor
  con mejor dicción puntuará más alto. Validado también con sherpa-python 2.0.1 en PC
  (from_zipformer2_ctc / from_transducer).
- **A/B con voz humana (08/11 noche)**: el usuario leyó un párrafo de referencia
  (61 caracteres, pronunciación de estudiante) con cada motor. Resultado:
  **Google 77% (47/61) vs Offline 69% (42/61)**. Análisis: ~la mitad de los errores
  del offline son HOMÓFONOS (得/的, 听/盯 tīng, 北/被, 工/公 — sonido correcto,
  carácter distinto) → el homophone replacer / LM los arreglaría; varios errores
  salieron en AMBOS motores (快→怪 kuài/guài, 我们 perdido) → pronunciación del
  lector, no del motor. Con el pinyin debajo, el offline es utilizable para
  seguir la clase. Nota de proceso: el A/B con Google falló dos veces por el
  conflicto de micro (grabación ON ahoga a Google en MIUI) — con grabación OFF
  funcionó; se bajó STARVATION_TIMEOUT a 15 s y un push de prefs roto por stdin
  VACIÓ el fichero de ajustes (restaurar ajustes por UI, no por fichero).
  Pendiente de pulir antes de fusionar a main: validar precisión con voz humana real
  (no solo TTS), quitar los modos debug cuando ya no hagan falta, y decidir el fluxo
  del ajuste de grabación con el motor offline.
- **CRASH nativo en clase real resuelto (28/11)**: el transducer de junio con el
  `tokens.txt` VIEJO (abril) que quedó en filesDir tras la migración abortaba en
  `getResult` (vocabulario desalineado → SIGABRT vía std::terminate). Arreglo
  estructural: `MODEL_VERSION` en OfflineSpeechEngine — si el marcador en filesDir
  no coincide con el código, se BORRA el directorio del modelo y se recopia entero.
  Verificado: transducer + tokens correctos = parciales crecientes, frase final
  autoguardada (`# motor=offline` en la cabecera, nuevo campo), sin crash.
- **Clase del 28/11 (08:33-10:02, 89 min, clase online vista en el PC)**: la app con el
  motor «Google en el móvil» (on-device) transcribió **614 líneas / 10.110 caracteres con
  densidad uniforme los 89 min** + grabación completa de 64 MB — la mejor sesión hasta
  la fecha. El modelo offline de Google para zh-CN se descargó al móvil en algún momento
  (el código 12 de hace semanas ya no aparece).
- **BUG de clase real (28/11) — el que el usuario reportó**: durante las PAUSAS de clase
  (30-40 s de silencio), el reconocedor online emite NO_MATCH cada 5-8 s; 6 seguidos
  contaban como fallo fatal → la reversión del VM cambiaba sola a «Google en línea»
  (exactamente el «se pasa al modelo online» que el usuario observó). FIX: NO_MATCH /
  SPEECH_TIMEOUT ya NO cuentan como fallos — solo reinician la escucha (los fallos
  reales: red, servidor, cliente, busy, audio siguen contando).
- **Confusión de nombres corregida**: los chips ahora son «Google en línea» /
  «Google en el móvil» / «Sherpa (beta)» — el usuario mezclaba «En el dispositivo»
  con «Offline (beta)».
- **Fix del silencio VERIFICADO (28/11)**: sesión del usuario con 2,7 min de
  silencio → sigue viva en el mismo motor, sin reversión, sin crash. (Detalle:
  con el fix, el engine en silencio no emite NO_MATCH cada 5-8 s como se esperaba —
  0 en el log — pero la sesión sobrevive, que es lo que importa.)
- **Clase del 03/12 diagnosticada con la telemetría nueva** (los .log por sesión):
  cabecera `motor=ondevice` pero la telemetría muestra el motor SHERPA reconociendo en
  tiempo real (+234 chunks/30 s) desde ~30 s tras el arranque. CAUSA RAÍZ: los cambios
  de motor a mitad de clase (manual por el usuario o reversión automática) NO
  actualizaban `activeEngineId` ni la cabecera — el fichero decía ondevice mientras
  corría Sherpa. La clase SÍ quedó capturada: 23 KB / 349 líneas (gramática de 批准,
  地道…). También hubo un intento abortado a los 17 s (1903).
- **FIX bookkeeping + traspaso (09/12)**: `restartWithEngine` ahora (a) actualiza
  `activeEngineId`, (b) registra el cambio como línea `# motor-cambio=<id> HH:mm:ss`
  en el .txt, (c) TRASPASA la grabación por SEGMENTOS: finaliza el segmento del motor
  saliente y el entrante graba en `<id>.pN.m4a` (`audioSegmentsOf` / `Session.audioFiles`,
  reproductor con chips "Parte N" en el detalle). Fix trivial: el log de inicio
  imprimía el objeto StateFlow en vez del valor de grabando.
- **REPRO del fallo on-device (09/12) — causa confirmada**: iniciar sesión on-device
  con zh-CN → `code=12` (ERROR_LANGUAGE_NOT_SUPPORTED) × 6 → reversión automática a
  Sherpa en 12 s, con `# motor-cambio=offline` + segmento `p2.m4a` + telemetría OK.
  El modelo offline de Google para chino en este móvil es INTERMITENTE: presente el
  28/11 mañana (89 min perfectos), ausente el 28/11 tarde, el 03/12 y el 09/12
  (Google lo elimina/evicta bajo presión de almacenamiento o actualizaciones — no hay
  API estable para retenerlo). CONCLUSIÓN PRÁCTICA: para clases, motores fiables son
  **Sherpa (offline, siempre presente)** o **Google en línea** (si la red acompaña);
  on-device es una lotería para zh-CN — HASTA HOY.
- **FIX raíz implementado (09/12): botón «Comprobar/descargar modelo» en Ajustes**.
  Descubrimientos de la implementación: (a) checkRecognitionSupport (API 33+) solo
  INFORMA — NO descarga; (b) la descarga exige triggerModelDownload (API 34+, solo
  "Descargar" con listener ModelDownloadListener onScheduled/onProgress/onSuccess);
  (c) ¡LA ETIQUETA DEL MODELO CHINO NO ES zh-CN SINO cmn-Hans-CN / cmn-Hant-TW! —
  consultando con zh-CN el servicio no matchea nunca (lo reveló el log del servicio:
  "ModelManager has support for: [... cmn-Hans-CN_v3056 ...]"). Mapeo en
  OnDeviceModelManager.queryTag(). VERIFICADO EN EL MÓVIL: botón → diálogo de Google
  "Descargar actualización en 普通话 (中国大陆) 52,97 MB" → confirmado → descarga en 42 s
  → "✓ Modelo descargado". El modelo cmn-Hans-CN sirve las peticiones zh-CN (alias),
  así que «Google en el móvil» vuelve a estar disponible y REINSTALABLE en un minuto
  siempre que Google lo evicte. También instalado es-ES on-device (ya lo estaba).
- **CADENA COMPLETA RESUELTA (09/12 noche) — matriz final en el Xiaomi 15 Ultra**:
  (1) el on-device exige la etiqueta cmn-Hans-CN también al RECONOCER (mapeo aplicado
  en buildIntent con OnDeviceModelManager.queryTag) — con zh-CN daba code=12 incluso
  con el modelo instalado; (2) VERIFICADO con la voz del usuario: on-device SIN
  grabación transcribe en vivo (我是学生 / 大家好我叫王改 / 我叫安凯 ✓);
  (3) on-device CON grabación activa → code=11 ERROR_CLIENT en bucle (MIUI otra vez);
  (4) Google online + grabación → starve → auto-degradación en 15 s (funciona, se
  pierde solo la grabación). MATRIZ RECOMENDADA PARA CLASES: Sherpa = transcripción +
  grabación SIEMPRE; Google online = transcripción (sacrifica grabación sola);
  on-device = transcripción SIN grabación (y solo si Google no ha evictado el modelo —
  si falla, botón Comprobar/descargar modelo).: «Google en el móvil» falla en clase normal y la
  app pasa sola al online (el usuario lo vivió de nuevo el 03/12). Hipótesis principal:
  CARRERA al arrancar — si el MediaRecorder de la grabación se hace con el micro antes
  que el reconocedor on-device, lo ahoga (patrón MIUI conocido); el 28/11 por la mañana
  ganó el reconocedor (funcionó 89 min), el 03/12 por la tarde perdió. Con el fix de
  NO_MATCH + inanición a 15 s, la app ahora suelta la grabación y reintenta on-device
  antes de rendirse — pero faltaba VISIBILIDAD de los errores del motor Google.
- **Telemetría de motores Google añadida (09/12)**: `DiagnosableEngine.diagLine` —
  GoogleSpeechEngine publica errores=$errCount últimoError=$code ready=$readyCount
  haceMs=$ago en la línea de diagnóstico del .log de sesión (OfflineSpeechEngine ya
  tenía la suya). La próxima clase dará el diagnóstico exacto de por qué falla.
- **Auto-parada por duración (09/12, petición del usuario tras clases largas)**:
  setting `auto_parada_min` (chips Nunca/1/60/90/120 min, defecto 120). Al llegar al
  límite: notificación en canal "avisos" (IMPORTANCE_DEFAULT, sobrevive al FGS,
  auto-cancel, al tocar abre la app) + notice en la UI + traza en el .log + stop()
  limpio (finalize + ClassService.stop). El chip "1 min" sirve para verificar en vivo.
  VERIFICADO: sesión de 60 s exactos → notificación id=3 + # fin= + traza .log.
  LECCIÓN de automatización: los BACK cierran el ModalBottomSheet entero y los
  swipe-down al inicio del contenido lo mantienen; los chips con scroll horizontal
  necesitan swipe izq→der en su fila (y=1466 era la fila de auto-parada).
- La app está instalada como debug; reinstalar con `-r` conserva datos.

## Hoja de ruta acordada

- **Fase 1 (siguiente, el gran bloque)**: motor offline propio (Vosk/sherpa-onnx) — la app
  dueña del `AudioRecord` alimenta reconocedor + grabación + análisis. Desbloquea:
  grabación+transcripción sin conflicto, sin pitidos, sin conexión, detección automática
  de idioma. Coste: +15-25 MB APK y +40-150 MB de modelo. Validar precisión comparando
  con Google sobre grabaciones reales.
- **Fase 2**: diccionario al toque (CC-CEDICT, +4-10 MB APK) con vocabulario guardado;
  diarización profesor/alumnos (sherpa speaker embedding, +25-30 MB); export Anki.
- **Fase 3**: "pulir con IA" post-clase (puntuación, homófonos, traducción vía LLM con API
  key del usuario); traducción ES bajo demanda con ML Kit offline (+60 MB).
- **Fase 4 (opcional)**: motor cloud premium (Google Cloud/Azure con diarización nativa,
  ~1-2 €/clase) — hueco ya previsto en `SpeechEngineFactory`.
- Descartado por ahora: APK release firmada (el usuario la pospuso).
