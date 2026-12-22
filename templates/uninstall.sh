#!/bin/ksh
# @MOD@ uninstall: removes the jar; the stock HMI classes are back from the
# next start. Runs when Mods/@MOD@/uninstall.txt exists. Keep LF line endings.

[[ ! -e "/mnt/app" ]] && mount -t qnx6 /dev/mnanda0t177.1 /mnt/app
mount -uw /mnt/app
rm -f /mnt/app/eso/hmi/lsd/jars/@MOD@.jar
sync
if [[ -e /mnt/app/eso/hmi/lsd/jars/@MOD@.jar ]]; then
    echo "error: could not remove /mnt/app/eso/hmi/lsd/jars/@MOD@.jar"
else
    echo "removed /mnt/app/eso/hmi/lsd/jars/@MOD@.jar"
fi
ls -l /mnt/app/eso/hmi/lsd/jars
