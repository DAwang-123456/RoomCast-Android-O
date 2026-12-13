#!/usr/bin/env bash
# SPDX-License-Identifier: Apache-2.0
# Synthetic sources only. No camera, microphone, font, file or remote input.
set -euo pipefail
cd "$(dirname "$0")/.."
dest=app/src/main/res/raw/colour_bars.ts
mkdir -p "$(dirname "$dest")"
tmp=$(mktemp)
trap 'rm -f "$tmp"' EXIT
filters='color=c=0x162A32:s=640x360:r=24:d=2'
x=40
for color in F7FCF9 F5CA47 26D7CB 50BD78 B897E3 EE5B52 4773D3; do
  filters+=",drawbox=x=$x:y=40:w=80:h=232:color=0x$color:t=fill"
  x=$((x + 80))
done
filters+=',drawbox=x=40:y=292:w=560:h=28:color=0x00796B:t=fill'
ffmpeg -nostdin -loglevel error -y \
  -f lavfi -i "$filters" -f lavfi -i 'sine=frequency=440:sample_rate=48000:duration=2' \
  -map 0:v:0 -map 1:a:0 -map_metadata -1 -c:v libx264 -threads:v 1 \
  -pix_fmt yuv420p -profile:v baseline -g 24 -bf 0 -bsf:v 'filter_units=remove_types=6' \
  -c:a aac -ac 1 -b:a 64k -metadata service_name=RoomCast -metadata service_provider=RoomCast \
  -f mpegts "$tmp"
ffmpeg -nostdin -loglevel error -xerror -i "$tmp" -map 0:v:0 -map 0:a:0 -f null -
cp "$tmp" "$dest"
