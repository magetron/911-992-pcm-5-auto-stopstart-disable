package de.audi.app.car.ui.adi.eco;

import de.audi.app.car.api.services.ICarEcoService;

/**
 * Entry points called from the few bytes that tools/build_mods.py adds to the
 * owner's own copy of EfficiencyAssistComponentADI. The added bytecode also
 * catches anything thrown here, so the stock component carries on regardless.
 */
public final class StartStopHook {
    private static StartStopDefaultOff instance;

    private StartStopHook() {
    }

    /** End of the eco service's serviceStarted(). */
    public static synchronized void attach(EfficiencyAssistComponentADI component, ICarEcoService service) {
        if (instance == null) {
            instance = new StartStopDefaultOff(component.getLogChannel());
        }
        instance.setUp(component.getCarUiCoreService(), service);
    }

    /** End of the component's tearDownCarEco(). */
    public static synchronized void detach() {
        if (instance != null) {
            instance.tearDown();
        }
    }
}
