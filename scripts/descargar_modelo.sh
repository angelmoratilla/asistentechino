#!/bin/sh
# Descarga el modelo transducer de junio 2025 y lo coloca en assets/model/.
# El modelo NO está en el repositorio (GitHub limita ficheros a 100 MB).
set -e
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2"
MODEL="sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30"
DIR="$(dirname "$0")/.."
DEST="$DIR/app/src/main/assets/model"
TMP="/tmp/modelo_asistentechino"
# La extracción va a $TMP: las rutas de origen del cp son ABSOLUTAS (con rutas
# relativas al directorio actual el script fallaba salvo que se lanzara desde $TMP).
mkdir -p "$DEST" "$TMP"
echo "descargando…"
curl -L --retry 3 -o "$TMP/modelo.tar.bz2" "$URL"
tar -xjf "$TMP/modelo.tar.bz2" -C "$TMP"
cp "$TMP/$MODEL/encoder.int8.onnx" "$TMP/$MODEL/decoder.onnx" \
   "$TMP/$MODEL/joiner.int8.onnx" "$TMP/$MODEL/tokens.txt" "$DEST/"
echo "modelo listo en $DEST"
