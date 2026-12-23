#!/bin/ksh
# Copies lsd.jar and the firmware name to the card. Changes nothing on the PCM.

OUT=$MEDIA_PATH/StartStop992
[[ ! -e /mnt/app ]] && mount -t qnx6 /dev/mnanda0t177.1 /mnt/app
mkdir -p $OUT
echo $RELEASE_VERSION > $OUT/firmware.txt
cp -f /mnt/app/eso/hmi/lsd/lsd.jar $OUT/lsd.jar
sync
ls -l $OUT
