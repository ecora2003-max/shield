#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
mkdir -p app/src/main/assets
# Artificial motion; deliberately modest scene complexity. No external media.
make_sample() {
  local codec=$1 size=$2 fps=$3 depth=$4 name=$5
  local out="app/src/main/assets/${name}.mp4"
  [ -s "$out" ] && return
  local fmt=yuv420p; local -a color=(-color_primaries bt709 -color_trc bt709 -colorspace bt709)
  if [ "$depth" = 10 ]; then
    fmt=yuv420p10le
    color=(-color_primaries bt2020 -color_trc smpte2084 -colorspace bt2020nc)
  fi
  local -a enc
  case "$codec" in
    avc) enc=(-c:v libx264 -preset ultrafast -crf 28 -threads 4 -g "$fps");;
    hevc) enc=(-c:v libx265 -preset ultrafast -crf 30 -x265-params "pools=4:frame-threads=2:keyint=$fps:hdr10=1:repeat-headers=1:master-display=G(13250,34500)B(7500,3000)R(34000,16000)WP(15635,16450)L(10000000,50):max-cll=1000,400" -tag:v hvc1);;
    av1) enc=(-c:v libsvtav1 -preset 13 -crf 44 -svtav1-params "lp=4:keyint=$fps" -tag:v av01);;
  esac
  echo "Generating $name"
  ffmpeg -nostdin -hide_banner -loglevel error -y -filter_threads 2 -f lavfi -i "testsrc2=s=$size:r=$fps" -t 1.5 -an -pix_fmt "$fmt" "${color[@]}" "${enc[@]}" -movflags +faststart "${out}.tmp.mp4" 2>"/tmp/shield-${name}.log"
  # Ensure color metadata is present in actual codec headers as well as the MP4.
  local p=1 t=1 m=1 bsf
  if [ "$depth" = 10 ]; then p=9; t=16; m=9; fi
  case "$codec" in
    av1) bsf="av1_metadata=color_primaries=$p:transfer_characteristics=$t:matrix_coefficients=$m:color_range=tv";;
    hevc) bsf="hevc_metadata=colour_primaries=$p:transfer_characteristics=$t:matrix_coefficients=$m:video_full_range_flag=0";;
    avc) bsf="h264_metadata=colour_primaries=$p:transfer_characteristics=$t:matrix_coefficients=$m:video_full_range_flag=0";;
  esac
  ffmpeg -nostdin -hide_banner -loglevel error -y -i "${out}.tmp.mp4" -map 0:v:0 -c:v copy -bsf:v "$bsf" -movflags +faststart+write_colr "$out"
  rm -f "${out}.tmp.mp4"
}
make_sample avc 1920x1080 60 8 avc_1080p60_sdr
make_sample av1 1920x1080 60 8 av1_1080p60_sdr
make_sample hevc 3840x2160 60 10 hevc_4k60_hdr
make_sample av1 3840x2160 60 8 av1_4k60_sdr
make_sample av1 3840x2160 60 10 av1_4k60_pq
make_sample av1 1920x1080 120 10 av1_1080p120_pq
make_sample hevc 3840x2160 120 10 hevc_4k120_hdr
make_sample av1 3840x2160 120 10 av1_4k120_pq
