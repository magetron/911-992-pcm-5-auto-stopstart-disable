package de.audi.app.car.ui.adi.eco;

import de.audi.app.car.api.services.ICarEcoService;

/** Called from the code tools/build.py adds to EfficiencyAssistComponentADI. */
public final class StartStopHook {
    private static StartStopDefaultOff instance;

    private StartStopHook() {
    }

    public static synchronized void attach(EfficiencyAssistComponentADI component, ICarEcoService service) {
        if (instance == null) {
            instance = new StartStopDefaultOff(component.getLogChannel());
        }
        instance.setUp(component.getCarUiCoreService(), service);
    }

    public static synchronized void detach() {
        if (instance != null) {
            instance.tearDown();
        }
    }
}
