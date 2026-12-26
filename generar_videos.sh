#!/usr/bin/env bash
# Genera videos de prueba por codec, todos con la misma imagen de origen.
# Uso:      ./generar_videos.sh [carpeta_salida]
# Ajustes:  SIZE=1920x1080 FPS=60 DUR=20 BR=8M ./generar_videos.sh salida
set -euo pipefail

OUT="${1:-videos}"
SIZE="${SIZE:-1280x720}"
FPS="${FPS:-30}"
DUR="${DUR:-10}"
BR="${BR:-3M}"
mkdir -p "$OUT"

ENCODERS="$(ffmpeg -hide_banner -encoders 2>/dev/null)"
FALLOS=0

# generar <archivo> <encoder de video> <encoder de audio> [opciones...]
generar() {
  local archivo="$OUT/$1" venc="$2" aenc="$3"; shift 3
  if ! grep -qw -- "$venc" <<<"$ENCODERS"; then
    echo "OMITIDO  $archivo (tu ffmpeg no incluye $venc)"
    FALLOS=1; return
  fi
  # testsrc2 trae contador de tiempo y movimiento: ayuda a ver saltos y cortes
  if ffmpeg -hide_banner -loglevel error -nostdin -y \
    -f lavfi -i "testsrc2=size=$SIZE:rate=$FPS:duration=$DUR" \
    -f lavfi -i "sine=frequency=440:sample_rate=48000:duration=$DUR" \
    -map 0:v -map 1:a \
    -c:v "$venc" -b:v "$BR" -pix_fmt yuv420p -g "$((FPS * 2))" "$@" \
    -c:a "$aenc" -b:a 128k -ac 2 "$archivo"
  then
    echo "OK       $archivo"
  else
    echo "ERROR    $archivo"
    rm -f "$archivo"; FALLOS=1
  fi
}

generar mpeg2.ts  mpeg2video aac     -g 15 -bf 2
# MPEG-4 Part 2, Simple Profile (sin cuadros B). La version CIF tiene tamano fijo:
# el decodificador por software de Android suele llegar solo hasta 352x288.
generar mpeg4.mp4 mpeg4      aac     -bf 0 -profile:v 0 -level:v 6 -tag:v mp4v -movflags +faststart
SIZE=352x288 FPS=30 BR=384k \
generar mpeg4_cif.mp4 mpeg4  aac     -bf 0 -profile:v 0 -level:v 3 -tag:v mp4v -movflags +faststart
generar h264.mp4  libx264    aac     -profile:v high -preset medium -movflags +faststart
generar h265.mp4  libx265    aac     -preset medium -tag:v hvc1 -x265-params log-level=error -movflags +faststart
generar vp8.webm  libvpx     libopus -deadline good -cpu-used 4
generar vp9.webm  libvpx-vp9 libopus -deadline good -cpu-used 4 -row-mt 1
# SVT-AV1 es rapido; si no esta, se usa libaom (mas lento)
if grep -qw libsvtav1 <<<"$ENCODERS"; then
  generar av1.mp4 libsvtav1  aac     -preset 8 -movflags +faststart
else
  generar av1.mp4 libaom-av1 aac     -cpu-used 6 -row-mt 1 -movflags +faststart
fi

echo
echo "Verificacion:"
for f in "$OUT"/{mpeg2.ts,mpeg4.mp4,mpeg4_cif.mp4,h264.mp4,h265.mp4,vp8.webm,vp9.webm,av1.mp4}; do
  [ -f "$f" ] || continue
  info="$(ffprobe -v error -select_streams v:0 \
    -show_entries stream=codec_name,profile,width,height,pix_fmt \
    -of csv=p=0 "$f" | head -n 1)"
  echo "  $(basename "$f"): $info"
done
exit "$FALLOS"
