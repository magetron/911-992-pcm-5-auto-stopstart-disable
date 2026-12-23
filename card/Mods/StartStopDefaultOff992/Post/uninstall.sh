#!/bin/ksh
mount -uw /mnt/app
rm -f /mnt/app/eso/hmi/lsd/jars/$MOD.jar
sync
ls -l /mnt/app/eso/hmi/lsd/jars
