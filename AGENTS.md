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
  Angel Moratilla `<angelmoratilla@gmail.com>`). Si git rechaza un push, preguntar al
  usuario: el cambio de clave SSH se hace con un procedimiento SUYO que NO se documenta
  en este fichero ni en ningún otro del repo (petición explícita del usuario; se coló
  una vez a finales de noviembre y hubo que reescribir el historial — que no se repita).
  `.zcode/` está excluido en `.gitignore` (planes internos de la herramienta).
  Fuera del repo por tamaño, cada uno con su script: el AAR de sherpa-onnx (48 MB,
  `scripts/descargar_sherpa.sh`) y el modelo transducer (160 MB,
  `scripts/descargar_modelo.sh`).

- Proyecto: `/home/angel/almacen/trabajo/ZAI/asistenteChino` (`almacen` es symlink a `/media/almacen`).
- **JDK 17**: `~/tools/jdk17` (Temurin, descargado a mano; el Java del sistema es 11 y NO sirve).
- **Gradle 8.9**: `~/tools/gradle89/gradle-8.9/bin/gradle` (el wrapper del proyecto ya funciona).
- **Android SDK**: `~/Android/Sdk` (licencias aceptadas; plataforma 35 instalada a mano).
- **adb**: `~/Android/Sdk/platform-tools/adb`.
- **Móvil de pruebas**: Xiaomi 15 Ultra (2506BPN68G, HyperOS/Android 15, pantalla
  1280x2772) conectado por USB con depuración.

### Comandos

```bash
# ANTES de compilar la APK (primera vez o clon nuevo) hay que descargar lo que NO
# viaja en el repo por tamaño. Sin el AAR el build se detiene con un aviso.
./scripts/descargar_sherpa.sh    # AAR de sherpa-onnx 1.13.8 (48 MB) → app/libs/
./scripts/descargar_modelo.sh    # modelo transducer de junio (160 MB) → assets/model/

# compilar + tests (SIEMPRE con JAVA_HOME; si filtras la salida con grep/pipe,
# verifica tú el exit code — ya nos ha pasado instalar una APK vieja por esto)
JAVA_HOME=/home/angel/tools/jdk17 ANDROID_HOME=/home/angel/Android/Sdk ./gradlew assembleDebug testDebugUnitTest

# instalar y lanzar en el móvil
~/Android/Sdk/platform-tools/adb install -r app/build/outputs/apk/debug/app-debug.apk
~/Android/Sdk/platform-tools/adb shell am start -n com.babelong.asistentechino/.MainActivity
```

La APK entregable se copia a `apk/AsistenteChino-v1.1.0-offline-debug.apk`.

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
ffplay -nodisp -autoexit -loglevel quiet /tmp/frase.mp3   # el móvil escucha por el micro (mpv ya no está instalado)
# logs del motor: adb logcat -s SpeechEngine ClassController
```

Recetas que han funcionado (13/12, motor «Google en el móvil», sin grabación):

- **Silencio sano**: en una habitación tranquila el reconocedor responde
  `onError code=7` (NO_MATCH) cada ~5 s y enseguida `onReadyForSpeech` — es la firma
  de «vivo y en silencio», ~3 reinicios por cada 30 s.
- **Parar con una frase a medias**: frase TTS de 15 s, `sleep 6.5` tras lanzar
  `ffplay` y tocar «Parar y guardar» → hay parcial en pantalla.
- **Provocar el caso parcial → NO_MATCH** (el de la clase del 10/12): la misma frase
  china con `ffplay … -volume 8` (bajita) → parcial `然后` y a los 4 s `code=7`.
- El TTS en español lo transcribe como inglés (`all in one more time`): no sirve
  para ese caso, el ruido rosa tampoco.
- Botón Empezar/Parar: en el volcado figura en (575,953) y ocupa el mismo hueco en
  los dos estados, aunque el texto del dump sea viejo (ver lecciones de abajo).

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
- **El dump de uiautomator da textos VIEJOS en etiquetas que cambian rápido** (el reloj
  del reproductor se leyó «00:00» durante segundos mientras sonaba) y también tras
  cambiar de estado la pantalla en vivo (seguía diciendo «Empezar a escuchar» y
  «En pausa» con la sesión escuchando). Para estado vivo, fiarse de
  `logcat -s SessionDetail SpeechEngine ClassController`; para ver la pantalla,
  `adb exec-out screencap -p > x.png` y mirar la imagen.
- Buscar un botón por subcadena engaña: «Borrar» también casa con el título del diálogo
  «¿Borrar esta clase?». Para botones, comparar el texto EXACTO.
- HyperOS IGNORA `cmd media_session volume --set 0` (se queda en 7). Para probar el
  reproductor sin emitir sonido: generar un m4a SILENCIOSO en el PC
  (`ffmpeg -f lavfi -i anullsrc=r=48000:cl=mono -t 48 -c:a aac -b:a 32k silencio.m4a`)
  y usarlo como audio de una sesión de prueba (ver el patrón de la sesión 2099).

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
│   ├── SpeechEngine.kt        # Interfaz + EngineState/FinalSegment(+uncertain)/RecognitionConfig;
│   │                          #   lastCallbackMs() = señal de vida del motor
│   ├── GoogleSpeechEngine.kt  # SpeechRecognizer con reinicio continuo, watchdog, mute, backoff.
│   │                          #   Flag onDevice=true → createOnDeviceSpeechRecognizer (API 31+)
│   ├── OfflineSpeechEngine.kt # Sherpa: dueño único del micro, cola PCM + hilo "sherpa-decode"
│   ├── PcmAudioCapture.kt     # AudioRecord 16 kHz + MediaCodec AAC → m4a
│   ├── OnDeviceModelManager.kt# Comprobar/descargar modelo on-device de Google; queryTag zh-CN→cmn-Hans-CN
│   └── SpeechEngineFactory.kt # Enum de motores: online / ondevice / offline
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
`.txt` con cabecera `# AsistenteChino v1` / `# inicio=` / `# idioma=` / `# titulo=` /
`# motor=`, líneas `mm:ss\ttexto`, pie `# fin=`; audio hermano `<mismo-nombre>.m4a`.
Marcadores por delante del texto, en este orden: `★` (importante), `≈` (DUDOSA: el
reconocedor la enseñó como parcial pero no la confirmó). A mitad de clase pueden
aparecer `# motor-cambio=<id> HH:mm:ss` y, por cada segmento de audio nuevo
(`<id>.pN.m4a`), `# audio=<n> <mm:ss>` con el minuto de la clase en que arranca — el
reproductor lo usa para saltar a una línea de esa parte.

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
   parciales). → **Monitor de inanición**: >45 s (sondeo cada 15 s) sin parcial no vacío
   ni frase final ⇒ soltar la grabación, recrear el reconocedor y avisar (la transcripción
   es prioritaria). Regla fina desde el 13/12: con NUESTRA grabación puesta se aplica
   tal cual (ahogado puede seguir «respondiendo»); sin grabación solo si además lleva
   45 s sin responder NADA (`SpeechEngine.lastCallbackMs()`). Antes cualquier pausa de
   45 s contaba como inanición: con el reconocedor SANO en silencio lo reiniciábamos sin
   necesidad (visto en la clase del 10/12). La convivencia real llegó con el motor
   offline (un solo dueño del micro).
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

## Estado actual (13/12/2026)

- **v1 completa + Fase 0 + frases importantes**: el usuario probó la app EN CLASE REAL
  ("funciona bastante bien") y pidió marcar frases. Implementado y VERIFICADO en el móvil
  de punta a punta: botón ★ (marca última frase) + estrella por línea + filtro «solo ⭐»
  en el detalle + export con prefijo ★; persistido como prefijo `★` en el .txt
  (`00:13\t★大家好…`), toggle idempotente, cabecera/pie intactos.
- Tests: 25 unitarios en verde (incluida regresión de precisión ms en applyImportantMark;
  los 6 últimos, del 13/12: marcador ≈ y arranque de cada parte de audio).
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
  funcionó; se bajó el período de sondeo del monitor de inanición a 15 s (el umbral
  siguió en 45 s) y un push de prefs roto por stdin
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
  (3) on-device CON grabación activa → code=11 (= ERROR_SERVER_DISCONNECTED; aquí se
  anotó una vez como ERROR_CLIENT, que es el 5) en bucle (MIUI otra vez);
  (4) Google online + grabación → starve → el monitor de inanición suelta la grabación.
  OJO con los tiempos: el umbral real es 45 s + sondeo cada 15 s (45-60 s); lo antes
  anotado aquí como «15 s» era el PERÍODO DE SONDEO — `STARVATION_TIMEOUT_MS` nunca
  cambió de 45 s en ningún commit.
  MATRIZ RECOMENDADA PARA CLASES: Sherpa = transcripción + grabación SIEMPRE; Google
  online = transcripción (sacrifica grabación sola); on-device = transcripción SIN
  grabación (y solo si Google no ha evictado el modelo — si falla, botón
  Comprobar/descargar modelo). CONFIRMADA POR EL USUARIO EN CLASE REAL EL 10/12 (abajo).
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
- **Clase del 10/12 (jueves, 19:05:43-20:06:57, 61 min) — «Google en el móvil» SIN
  grabación**: el modelo descargado el 09/12 seguía presente y el motor aguantó LA CLASE
  ENTERA sin cambio de motor, sin crash y sin reversión (`ready` 3→352, ~350 reinicios
  auto-curados; 112 errores: 3 al arrancar con code=11 y, a partir del 4.º, code=7
  NO_MATCH). El usuario arrancó a las 19:04:57 CON grabación → code=11 ×3 sin llegar a
  `ready` en 30 s → paró y reinició sin grabación 9 s después (aplicó la matriz él solo;
  primera línea a los 11 s; esta clase NO tiene audio). Captura: 240 líneas / 3.883
  hanzi = 65 hanzi/min, frente a 114 del 28/11 con el mismo motor — clase más
  participativa (alumnos contestando, español suelto) y/o modelo nuevo: lo descargado
  el 09/12 era una «actualización»; sin grabación no se puede dirimir. ⭐ = 0 por tercera
  clase consecutiva. Ajustes del móvil tras la clase: motor=ondevice, grabar_audio=false,
  auto-parada 120.
  **Dos defectos encontrados en esta clase (ARREGLADOS el 13/12, ver entrada siguiente)**:
  (a) *Parcial descartado en NO_MATCH*: `onError(NO_MATCH)` solo reiniciaba la escucha; el
  parcial que estaba en pantalla no se guarda nunca (y se queda pegado hasta el
  siguiente). De 69 parciales muestreados por el .log, 19 no están en el .txt (entre 3 y
  19 serían descartados; p. ej. `我们不读了跟夏洛特不同另一个孩子卢卡他选` → luego solo se
  guardó `刚空力学校普通`). Los huecos de 108 s (32:24) y 164 s (56:06) NO fueron
  silencio: había parcial en pantalla.
  (b) *Falsos positivos del monitor de inanición*: `lastEngineActivityMs` solo la
  refrescan parciales no vacíos, finales y TRANSICIONES a Listening (repetir `Listening`
  no emite: el StateFlow no cambia) — NO_MATCH y onReady no cuentan. Con el reconocedor
  SANO en silencio disparaba a los 45-60 s: `stop()+start()` hacia las ~20:03 y ~20:05
  (reinicios → 0 en el .log; sin traza propia, solo Log.w). Inocuo sin grabación; con
  grabación + motor Google mataría la grabación con un aviso falso.
  Homófonos del on-device tan malos como los de Sherpa: 何尝 14 aciertos vs 13 variantes
  (合唱/核桃/核糖/和常/合常/河长/和糖/荷塘/核长), 反问 3 vs 5, 出息 1 vs 5, 应试教育 0.
- **13/12 — «hazlo todo, incluido los force-push» (petición del usuario tras el informe
  de la clase)**. Hecho; VERIFICADO en el móvil todo lo que no necesita sonido:
  (a) *Frases dudosas*: `FinalSegment.uncertain` → `TranscriptLine.uncertain` → prefijo
      `≈` en el .txt (tras el ★). `GoogleSpeechEngine.flushPendingPartial()` entrega el
      parcial como dudosa cuando un turno termina sin frase final (cualquier `onError`
      del reconocedor actual, recreación, `failFatal`) y limpia el parcial (hasta se
      quedaba pegado en pantalla). `ClassController.flushPendingPartial()` hace lo mismo,
      y EN SÍNCRONO antes de parar el motor, al parar la sesión, cambiar de motor o en el
      reinicio por inanición. UI: «≈ dudosa» junto a la hora y texto al 75 %; export
      con `≈`. VERIFICADO: parse/★/export (6 tests) y renderizado en el detalle con una
      sesión sintética. **VERIFICADO EN VIVO (13/12, con permiso del usuario)**:
      (i) frase china cortada a los 6,5 s → `00:53 ≈我们今天要学习一个很重要的鱼法点`
      + traza «guardado como dudoso al parar»; (ii) el caso exacto de la clase:
      chino a volumen bajo → parcial `然后` → `onError code=7` → «parcial sin
      confirmar, guardado como dudoso» → `00:33 ≈然后` en el .txt; (iii) en el
      detalle, «≈ dudosa» junto a la hora y texto atenuado, con pinyin coloreado.
  (b) *Inanición*: regla fina (ver trampa 5) + traza `inanición: …` en el .log.
      VERIFICADO EN VIVO: 72 s seguidos sin texto (solo NO_MATCH cada ~5 s) →
      `reinicios` 3→8→13→16 sin resetearse a 0 y ninguna línea de inanición.
  (c) *Salto a línea con audio en varias partes*: `# audio=<n> <mm:ss>` al abrir
      segmento; `Session.audioStartMs` (en sesiones antiguas, la hora del
      `# motor-cambio`); el toque elige la parte y el segundo dentro de ella; el
      reproductor va con `key(file)` (el anterior se libera y el salto espera a que el
      nuevo esté preparado). VERIFICADO en el móvil con trazas: 00:45 → parte 2, salto
      a 5 s, reloj 5,0→18,4 s; 00:20 → parte 1, salto a 20 s; fin a los 48 s.
  (d) *AAR de sherpa-onnx fuera del repo* (`scripts/descargar_sherpa.sh` con huella
      SHA-256; el build avisa si falta) y (e) *historial de develop REESCRITO* con
      git-filter-repo: fuera las notas de clave (11 commits) y los binarios muertos (el
      AAR y el modelo CTC de abril) — el repo pasa de ~70 MB a 322 KB. Los hashes de
      develop cambiaron desde el 28/11 (main intacto: 7aaec98). GitHub sigue sirviendo
      los commits antiguos por hash hasta que él los purgue: hace falta un ticket a
      GitHub Support (el repo es PÚBLICO). Respaldo local previo a la reescritura:
      `../asistenteChino-respaldo-2026-12-13.bundle` (borrar cuando el usuario dé el OK).
- La app está instalada como debug; reinstalar con `-r` conserva datos.

## Hoja de ruta acordada

- **Fase 1 (IMPLEMENTADA en develop: motor Sherpa; falta validar con el profesor y
  decidir el flujo del ajuste de grabación)**: motor offline propio — la app dueña del
  `AudioRecord` alimenta reconocedor + grabación + análisis. Desbloquea:
  grabación+transcripción sin conflicto, sin pitidos, sin conexión.
- **Pendiente tras el 13/12**: (1) corrección de homófonos (何尝→合唱…) por contexto,
  pendiente de decisión; (2) el usuario tiene que abrir el ticket a GitHub Support
  para purgar del servidor los commits antiguos.
- **Fase 2**: diccionario al toque (CC-CEDICT, +4-10 MB APK) con vocabulario guardado;
  diarización profesor/alumnos (sherpa speaker embedding, +25-30 MB); export Anki.
- **Fase 3**: "pulir con IA" post-clase (puntuación, homófonos, traducción vía LLM con API
  key del usuario); traducción ES bajo demanda con ML Kit offline (+60 MB).
- **Fase 4 (opcional)**: motor cloud premium (Google Cloud/Azure con diarización nativa,
  ~1-2 €/clase) — hueco ya previsto en `SpeechEngineFactory`.
- Descartado por ahora: APK release firmada (el usuario la pospuso).
