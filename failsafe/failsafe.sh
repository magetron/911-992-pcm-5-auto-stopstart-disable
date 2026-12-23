#!/bin/ksh
# Deletes the two mods and restarts the PCM. Put this file on its own in the
# root of a spare FAT32 card or USB stick, insert it and turn the ignition on.
# Don't put it on the install card.

A=/mnt/app/eso/hmi/lsd/jars/StartStopDefaultOff992.jar
B=/mnt/app/eso/hmi/lsd/jars/StartStopJoker992.jar
LOG=${0%/*}/failsafe.log

if [[ ! -e $A && ! -e $B ]]; then
    echo "nothing to remove" >> $LOG
    exit
fi
mount -uw /mnt/app
rm -f $A $B
sync
if [[ -e $A || -e $B ]]; then
    echo "could not remove the mods" >> $LOG
    exit
fi
echo "removed the mods, restarting" >> $LOG
sync
echo gem-reset > /dev/ooc/system
