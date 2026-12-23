#!/bin/ksh
# Runs once, at the first start after the update. Builds $MOD.jar from the
# PCM's own classes, then the ModKit restarts the PCM and the HMI loads it.

JARS=/mnt/app/eso/hmi/lsd/jars
LSD=/mnt/app/eso/hmi/lsd/lsd.jar
RECIPE=$MOD_PATH/$RELEASE_VERSION.bin
OUT=$MOD_PATH/out.txt

finish() {
    echo "$1"
    for card in /fs/sda0 /fs/sdb0 /fs/usb0_0; do
        if [[ -d $card/Mods/$MOD ]]; then
            mount -uw $card
            echo "$MOD: $1" >> $card/StartStop992-result.txt
        fi
    done
    sync
    exit
}

[[ -e $RECIPE ]] || finish "not installed, $RELEASE_VERSION is not supported yet"

sleep 30 # let the screen come up first
mount -uw /mnt/app

# same Java and libraries as lsd.sh
LIBS=/eso/lib:/ifs/jre/lib:/ifs/jre/bin:/armle/lib:/armle/usr/lib:/armle/lib/dll:/root/lib-target
export LD_LIBRARY_PATH=$LIBS

# lsd.jxe has the Java class library in it, lsd.jar is the backup
for boot in /ifs/lsd.jxe $LSD; do
    /ifs/jre/bin/j9 -noverify -Xmx32m \
        -Djava.library.path=$LIBS -Dcom.ibm.oti.vm.bootstrap.library.path=$LIBS \
        -Xbootclasspath:$MOD_PATH/patcher.jar:$boot \
        startstop992.Patcher $RECIPE $LSD $JARS/$MOD.jar > $OUT 2>&1 &
    pid=$!
    n=0
    while kill -0 $pid 2>/dev/null; do
        if [[ $n -ge 120 ]]; then
            kill -9 $pid
            break
        fi
        sleep 1
        n=$((n + 1))
    done
    out=$(<$OUT)
    echo "$out"
    case "$out" in
        *"result: installed"*) finish "installed" ;;
        *"result: failed"*) finish "not installed, ${out##*result: failed, }" ;;
    esac
done
finish "not installed, Java did not start"
