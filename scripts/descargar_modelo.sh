#!/bin/sh
# Descarga el modelo transducer de junio 2025 y lo coloca en assets/model/.
# El modelo NO está en el repositorio (GitHub limita ficheros a 100 MB).
set -e
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models/sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30.tar.bz2"
DIR="$(dirname "$0")/.."
DEST="$DIR/app/src/main/assets/model"
mkdir -p "$DEST" /tmp/modelo_asistentechino
echo "descargando (~126 MB)…"
curl -L --retry 3 -o /tmp/modelo_asistentechino/modelo.tar.bz2 "$URL"
tar -xjf /tmp/modelo_asistentechino/modelo.tar.bz2 -C /tmp/modelo_asistentechino
cp sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30/encoder.int8.onnx \
   sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30/decoder.onnx \
   sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30/joiner.int8.onnx \
   sherpa-onnx-streaming-zipformer-zh-int8-2025-06-30/tokens.txt "$DEST/"
echo "modelo listo en $DEST"
