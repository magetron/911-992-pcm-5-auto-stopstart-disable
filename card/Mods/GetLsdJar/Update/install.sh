#!/bin/ksh
# GetLsdJar: copies your head unit's own lsd.jar and release name to the card,
# so tools/build_mods.py can build the mods from them. It writes only to the
# card. Runs as a Mods/<mod>/Update part of the MH2p SD ModKit.
# Keep LF line endings.

SRC=/mnt/app/eso/hmi/lsd/lsd.jar
if [[ -z "$MEDIA_PATH" || ! -d "$MEDIA_PATH" ]]; then
    echo "error: MEDIA_PATH not set, this must run as an Update part"
    exit 1
fi
OUT="$MEDIA_PATH/StartStop992"
[[ ! -e "/mnt/app" ]] && mount -t qnx6 /dev/mnanda0t177.1 /mnt/app
mkdir -p "$OUT"
echo "$RELEASE_VERSION" > "$OUT/firmware.txt"
if cp -f "$SRC" "$OUT/lsd.jar"; then
    echo "copied $SRC to $OUT/lsd.jar"
else
    echo "error: could not copy $SRC"
fi
sync
ls -l "$OUT"
