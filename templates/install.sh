#!/bin/ksh
# @MOD@: @ABOUT@.
# Built for @FIRMWARE@ from that unit's own classes; refuses anything else.
# lsd.sh puts every jar in /mnt/app/eso/hmi/lsd/jars ahead of the stock HMI,
# so the classes in this jar replace the originals. Removing the jar undoes it.
# Runs as a Mods/<mod>/Update part of the MH2p SD ModKit. Keep LF line endings.

if [[ "$RELEASE_VERSION" != "@FIRMWARE@" ]]; then
    echo "error: built for @FIRMWARE@, this unit is $RELEASE_VERSION; nothing changed"
    exit 1
fi
if [[ ! -f "$MOD_PATH/@MOD@.jar" ]]; then
    echo "error: $MOD_PATH/@MOD@.jar missing; nothing changed"
    exit 1
fi

[[ ! -e "/mnt/app" ]] && mount -t qnx6 /dev/mnanda0t177.1 /mnt/app
mount -uw /mnt/app
if [[ ! -d /mnt/app/eso/hmi/lsd/jars ]]; then
    echo "error: /mnt/app/eso/hmi/lsd/jars does not exist; nothing changed"
    exit 1
fi

if cp -f "$MOD_PATH/@MOD@.jar" /mnt/app/eso/hmi/lsd/jars/@MOD@.jar; then
    echo "installed /mnt/app/eso/hmi/lsd/jars/@MOD@.jar"
else
    echo "error: cp failed, removing any partial copy"
    rm -f /mnt/app/eso/hmi/lsd/jars/@MOD@.jar
fi
sync
ls -l /mnt/app/eso/hmi/lsd/jars
