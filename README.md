# 911 992 PCM 5: auto start/stop disable

Turns auto start/stop off each time you start the engine, so you don't have to press the button. For the 992.1 with PCM 5. Installs from an SD card.

There is a second mod that lets you put start/stop on the programmable steering wheel key. The PCM software already has that option, but my firmware hides it on the 992. Some other 992s have it as standard.

The engine ECU is not touched. The PCM sends the same "off" request as the A OFF button.

## Will it work on my car?

I've installed this on my own 2020 car, with firmware `MH2p_ER_POG35_P2656`. The mods won't install on any other version for now, see [Other firmware](#other-firmware). PCM 6 won't work.

If your car has the mode switch, try Individual mode first. Some owners [save start/stop off there](https://rennlist.com/forums/992/1407770-engine-auto-start-stop-permanent-turnoff-2.html).

## Install

This is at your own risk. If it goes wrong you could end up with a black screen, and it may affect your warranty.

1. Download `StartStop992-card.zip` from [Releases](../../releases) and unzip it to the root of an empty FAT32 SD card. It includes [LawPaul's ModKit](https://github.com/LawPaul/MH2p_SD_ModKit). If you only want one of the mods, delete the other from `Mods`.
2. Put `failsafe/failsafe.sh` on a second card or USB stick, see below.
3. Park outside, leave the engine running and run the ModKit update from the card.
4. Leave the card in. The PCM starts, installs the mods in the background, then restarts once. This takes a few minutes.
5. `StartStop992-result.txt` on the card should say `installed`.

If you turn start/stop back on yourself, it stays on until you switch the ignition off. Wait about 20 seconds after starting the engine before you do.

To uninstall, add an empty `uninstall.txt` to the mod's folder on the card and run the update again. A PCM update from the dealer will probably remove the mods too.

## Black screen?

Insert the card or stick with `failsafe.sh` in its root and turn the ignition on. It deletes both mods and restarts the PCM. I haven't had to use it, so it's untested on a real car.

Don't put it on the install card, or it will remove the mods at the next start.

## How it works

The PCM's screen software is written in Java. Jars in `/mnt/app/eso/hmi/lsd/jars` are loaded before the stock classes, so a class in there replaces the original.

There is no Porsche code in this repo. The `.bin` files say which bytes to copy from the classes on your PCM and what to insert, and [Patcher](src/startstop992/Patcher.java) builds the jar from that in the car.

- [StartStopDefaultOff](src/de/audi/app/car/ui/adi/eco/StartStopDefaultOff.java) waits for the engine to start, then sends the "off" request.
- For the steering wheel key, `StartStopOffJokerKeyAction.isAvailableOnSteeringWheel()` returns false on a 992 in my firmware. The patch makes it return true.

## Other firmware

You need Python 3 and to be comfortable with the risk, as you'd be the first to try it.

1. Copy `card/Mods/GetLsdJar` to `Mods` on a ModKit card and run the update. It copies `lsd.jar` and your firmware name to the card.
2. Run `python tools/build.py lsd.jar <firmware name> --force`.
3. Copy the two `StartStop` folders from `card/Mods` to the card and install as above.

If it works, open an issue with your firmware name and I'll add it. Please don't upload `lsd.jar`, it's Porsche's code.

## Licence

[CC BY-NC-SA 4.0](LICENSE), same as the ModKit. Thanks to LawPaul, none of this would work without it.

Not affiliated with Porsche.
