# Auto start/stop off by default on a Porsche 992 (PCM 5)

Software-only mods for the PCM 5 head unit in the 992.1:

- **StartStopDefaultOff992**: after each engine start, the head unit asks for auto start/stop off. It is the same request the A OFF button on the screen sends.
- **StartStopJoker992**: lets you assign auto start/stop to the programmable steering-wheel key. The head unit software has this option but hides it on the 992.

No ECU tune, no PIWIS, no wiring. The engine control unit is not modified: its default is still "on", and the head unit presses the button for you.

## Status

Working on **one car**: a model year 2020 992.1 with firmware `MH2p_ER_POG35_P2656` (December 2026). Please read this as "it can be done", not as a finished product.

- The start/stop logic in `classes/` is byte for byte what runs in that car. The way it is hooked in was simplified for this repository (see [How it works](#how-it-works)). The new hook passes the desktop tests here, but **has not been installed in a car yet**.
- `GetLsdJar` and `failsafe.sh` have not been run in a car yet either.
- Other firmware versions: untested. The build tool refuses them unless you override it.

## Try these first

- **Individual drive mode.** If your car has the mode switch, several 992 owners report that they save start/stop off in Individual and select it after starting ([Rennlist thread](https://rennlist.com/forums/992/1407770-engine-auto-start-stop-permanent-turnoff-2.html)).
- **A plug-in module.** At least one shop lists one for the 992. I have not tried it.

## Risks

- You are changing the software of a head unit that is expensive to replace. A mistake could leave you with a black screen. You do this at your own risk, with no warranty of any kind.
- It may affect your warranty, and rules on changing start/stop behaviour differ by country. Check your own situation.
- A dealer PCM update will probably remove the mods.
- Install while parked in the open air with the engine running, and do not switch off during the update.

## What you need

- A 992.1 with PCM 5 (MH2p). PCM 6 cars are different and not supported.
- A FAT32 SD card prepared with [LawPaul's MH2p SD ModKit](https://github.com/LawPaul/MH2p_SD_ModKit). It does the hard part: running scripts on the head unit from an SD card. Read its instructions first.
- A computer with Python 3.8 or newer.
- A second FAT32 card or USB stick for the failsafe.

## Install

This repository contains no Porsche code, so you build the mods from your own head unit's files.

1. **Get your files.** Copy `card/Mods/GetLsdJar` to `Mods/` on the ModKit card and run the ModKit update in the car. It only copies. The card then holds `StartStop992/lsd.jar` (about 100 MB) and `StartStop992/firmware.txt`.
2. **Build on your computer**, using the name in `firmware.txt`:
   ```
   python tools/build_mods.py path/to/lsd.jar --firmware MH2p_ER_POG35_P2656
   ```
3. **Test the failsafe.** Put only `failsafe/failsafe.sh` on the second card or stick. With the PCM fully off, insert it, switch the ignition on and wait two minutes. `failsafe.log` should say `jars present: none`. If there is no log, stop here: you have no recovery route.
4. **Install.** Remove `GetLsdJar` from the ModKit card, copy the folders from `out/Mods/` to `Mods/`, and run the ModKit update again. Either mod works without the other.
5. **Check.** Switch the car off, wait until the PCM has shut down, then start the engine. Start/stop should switch itself off. For the key, look for auto start/stop in the programmable key settings.

If you turn start/stop back on by hand more than about 20 seconds after starting the engine, it stays on until the next ignition cycle.

**Uninstall:** put an empty `uninstall.txt` in the mod's folder on the card (`Mods/StartStopDefaultOff992/uninstall.txt`) and run the ModKit update again.

**Black screen?** Insert the failsafe card with the PCM off and switch the ignition on. It deletes these two jars and nothing else, then restarts the unit once. Never leave `failsafe.sh` on the ModKit card: it would remove the mods on the next start.

## How it works

The PCM 5 interface is a Java application. At start, its launch script puts every jar in `/mnt/app/eso/hmi/lsd/jars` ahead of the stock classes, so a jar with a class of the same name replaces the original. Remove the jar and the car is back to stock.

**Default off.** `tools/build_mods.py` appends one call to the end of two stock methods in `EfficiencyAssistComponentADI`: one where the start/stop service becomes available, one where it goes away. Both calls are wrapped so that a fault in this code cannot reach the stock code. [`StartStopDefaultOff`](src/de/audi/app/car/ui/adi/eco/StartStopDefaultOff.java) then:

1. arms when the ignition goes on, and waits for the engine to run
2. sends "off" if start/stop reads on (at most 4 times per ignition cycle)
3. stops for that ignition cycle once it reads off 20 seconds or more after engine start, so your own choice sticks

**Steering-wheel key.** `StartStopOffJokerKeyAction.isAvailableOnSteeringWheel()` returns false when the car is a 992. The tool changes that one constant to true. I do not know why Porsche hides it.

## Other firmware

`--allow-untested` builds for a firmware not listed in the tool. It still stops if your classes do not have the expected shape, but that does not prove the result works. Only do this if you understand the code and your failsafe test passed. If it works, please open an issue with your exact `firmware.txt` line so it can be added. **Never upload `lsd.jar` or a built jar:** they contain Porsche's code.

## Rebuilding and testing

`classes/` is compiled from `src/` with ECJ 4.6.1 (`-source 1.5 -target jsr14`, which gives the Java 1.4 class files this unit uses) against `lsd.jar`. ECJ could not read the full jar, so split it into two smaller ones for the classpath.

- `StartStopDefaultOffTest` runs the logic against simulated car signals.
- `PatchedHmiTest` runs the patched stock classes from your own `lsd.jar` with simulated services.

## Credits and licence

- [LawPaul](https://github.com/LawPaul) for the MH2p SD ModKit, which makes this possible. The ModKit is not included here.
- Licensed under [CC BY-NC-SA 4.0](LICENSE), like the ModKit. No commercial use.

Not affiliated with or endorsed by Porsche or Audi. Names are used only to say what this works with.
