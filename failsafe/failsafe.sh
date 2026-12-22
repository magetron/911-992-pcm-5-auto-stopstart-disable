#!/bin/ksh
# 992-1-mod failsafe: removes this project's jars from the HMI, nothing else.
# Use only if the screen no longer starts (or misbehaves) after installing
# StartStopJoker992 or StartStopDefaultOff992.
#
# Copy this file to the ROOT of a spare SD card or USB stick (nothing else
# needed on it), insert it and switch the ignition on. The ModKit boot hook
# (modkit_persist.sh) runs it with ksh about 20 s into every boot, before any
# Post/Persist mod. It remounts /mnt/app writable only if one of the jars is
# there. If it removed a jar it restarts the unit once (the same gem-reset the
# ModKit uses after a Post part); the restart then finds no jar and does not
# restart again. It leaves fc.jar (Phone_FullScreen) and every factory jar
# alone. A log goes to failsafe.log next to this file.
# Never put it on the ModKit install card. Remove the card afterwards.
# Keep LF line endings.

JARS=/mnt/app/eso/hmi/lsd/jars
LOG="${0%/*}/failsafe.log"
removed=0

found=""
for j in StartStopJoker992.jar StartStopDefaultOff992.jar; do
    [[ -e "$JARS/$j" ]] && found="$found $j"
done
echo "$(date) failsafe started, jars present:${found:- none}" >> "$LOG"

if [[ -n "$found" ]]; then
    if mount -uw /mnt/app >> "$LOG" 2>&1; then
        echo "$(date) mount -uw /mnt/app ok" >> "$LOG"
    else
        echo "$(date) mount -uw /mnt/app FAILED, trying rm anyway" >> "$LOG"
    fi
    for j in $found; do
        rm -f "$JARS/$j"
        if [[ -e "$JARS/$j" ]]; then
            echo "$(date) could not remove $JARS/$j" >> "$LOG"
        else
            echo "$(date) removed $JARS/$j" >> "$LOG"
            removed=1
        fi
    done
    sync
fi
echo "$(date) failsafe done, removed=$removed" >> "$LOG"
ls -l "$JARS" >> "$LOG" 2>&1
sync
if [[ $removed = 1 ]]; then
    echo "$(date) restarting the unit once" >> "$LOG"
    sync
    echo gem-reset > /dev/ooc/system
fi
