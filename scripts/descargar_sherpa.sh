#!/bin/sh
# Descarga el AAR de sherpa-onnx (motor de voz offline) y lo coloca en app/libs/.
# El AAR (48 MB) NO está en el repositorio: GitHub avisa a partir de 50 MB.
set -e
VERSION="1.13.8"
URL="https://github.com/k2-fsa/sherpa-onnx/releases/download/v$VERSION/sherpa-onnx-$VERSION.aar"
# Huella del AAR oficial de esa versión: si no coincide, no se instala.
SHA256="633c24321e06b1fe79feafa03ea16cbc0f8a286641e2da3559bac91bdb13bd96"
DIR="$(cd "$(dirname "$0")/.." && pwd)"
DEST="$DIR/app/libs"
TARGET="$DEST/sherpa-onnx-$VERSION.aar"
mkdir -p "$DEST"
echo "descargando sherpa-onnx $VERSION (~48 MB)…"
curl -L --retry 3 -o "$TARGET.part" "$URL"
if ! echo "$SHA256  $TARGET.part" | sha256sum -c - >/dev/null; then
    rm -f "$TARGET.part"
    echo "ERROR: el AAR descargado no coincide con la huella de la versión $VERSION." >&2
    exit 1
fi
mv "$TARGET.part" "$TARGET"
echo "sherpa-onnx $VERSION listo en $TARGET"
