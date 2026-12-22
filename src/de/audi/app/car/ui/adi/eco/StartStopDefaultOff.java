package de.audi.app.car.ui.adi.eco;

import de.audi.app.car.api.services.ICarEcoService;
import de.audi.app.car.ui.common.IAppCarUiCoreService;
import de.audi.atip.log.LogChannel;
import de.audi.atip.utils.generics.Consumer;
import de.audi.atip.utils.reactive.observables.Subscription;
import de.audi.atip.utils.reactive.properties.ReadOnlyProperty;
import de.audi.mib.system.ISysServices;
import de.audi.mib.system.power.IPowerState;

/**
 * 992-1-mod: asks for auto start/stop OFF once per ignition cycle.
 *
 * Inputs (all read-only subscriptions):
 *  - power state, clamp 15 (ignition): arms on each off-to-on change
 *  - efficiency-assist start/stop value (DSI attribute 48): TRUE means the
 *    function is on; the 992 screen's "A OFF" toggle shows its inverse
 *  - engine running (HMI CarState: engine speed above 0)
 * Output: the same request as the on-screen A OFF toggle and the
 * steering-wheel key, startStopCtrl().accept(FALSE).
 *
 * While armed and the engine runs: if the value reads on, request off. At
 * most MAX_REQUESTS per ignition cycle; a repeat with no "off" reading in
 * between waits RETRY_GAP_MS. Done (disarmed for the rest of the ignition
 * cycle) when the value reads off SETTLE_MS or more after engine start, or
 * when it reads on after staying off through that settling time (the
 * driver's own choice). Also disarms after MAX_REQUESTS, WINDOW_MS after
 * arming, or at ignition off. The window is a backstop; a wall-clock jump
 * (GPS time) restarts it instead of ending it. Every entry point catches
 * Throwable, so a fault here cannot reach the HMI code that calls it. The
 * request is sent with no lock held.
 */
final class StartStopDefaultOff {
    private static final String TAG = "[992mod StartStopDefaultOff] ";
    private static final int LOG_INFO = 1000000;
    private static final int LOG_ERROR = 10000;
    private static final long WINDOW_MS = 600000L;
    private static final long CLOCK_JUMP_MS = 3600000L;
    private static final long RETRY_GAP_MS = 3000L;
    private static final long SETTLE_MS = 20000L;
    private static final int MAX_REQUESTS = 4;

    private final LogChannel log;
    private final Object lock = new Object();

    private Subscription stateSub;
    private Subscription powerSub;
    private Subscription engineSub;

    private Consumer<Boolean> ctrl;
    private Boolean state;
    private boolean clamp15;
    private boolean armed;
    private boolean engineOn;
    private long engineStartAt;
    private long offSince = -1L;
    private boolean offSeenSinceRequest;
    private long armedAt;
    private long lastRequestAt;
    private int requests;

    StartStopDefaultOff(LogChannel log) {
        this.log = log;
    }

    void setUp(IAppCarUiCoreService core, ICarEcoService service) {
        try {
            tearDown();
            ISysServices sys = core.getSysServices();
            ReadOnlyProperty<Boolean> startStop = service.efficiencyAssist().startStop();
            Consumer<Boolean> startStopCtrl = service.efficiencyAssist().startStopCtrl();
            synchronized (this.lock) {
                this.ctrl = startStopCtrl;
            }
            this.stateSub = startStop.subscribe(new Consumer<Boolean>() {
                public void accept(Boolean value) {
                    onState(value);
                }
            });
            this.engineSub = sys.carState().engineRunning().subscribe(new Consumer<Boolean>() {
                public void accept(Boolean value) {
                    onEngine(value);
                }
            });
            this.powerSub = sys.power().powerState().subscribe(new Consumer<IPowerState>() {
                public void accept(IPowerState value) {
                    onPower(value);
                }
            });
            info("set up");
        } catch (Throwable t) {
            error("setUp", t);
        }
    }

    void tearDown() {
        try {
            cancel(this.stateSub);
            cancel(this.engineSub);
            cancel(this.powerSub);
            this.stateSub = null;
            this.engineSub = null;
            this.powerSub = null;
            synchronized (this.lock) {
                this.ctrl = null;
                this.armed = false;
            }
        } catch (Throwable t) {
            error("tearDown", t);
        }
    }

    private void onState(Boolean value) {
        try {
            Consumer<Boolean> send;
            synchronized (this.lock) {
                boolean off = value != null && !value.booleanValue();
                this.state = value;
                if (off) {
                    this.offSeenSinceRequest = true;
                    if (this.offSince < 0L) {
                        this.offSince = System.currentTimeMillis();
                    }
                }
                send = decide();
                if (!off) {
                    this.offSince = -1L;
                }
            }
            fire(send);
        } catch (Throwable t) {
            error("onState", t);
        }
    }

    private void onEngine(Boolean value) {
        try {
            Consumer<Boolean> send;
            synchronized (this.lock) {
                boolean on = value != null && value.booleanValue();
                if (on && !this.engineOn) {
                    this.engineStartAt = System.currentTimeMillis();
                }
                this.engineOn = on;
                send = decide();
            }
            fire(send);
        } catch (Throwable t) {
            error("onEngine", t);
        }
    }

    private void onPower(IPowerState value) {
        try {
            if (value == null) {
                return;
            }
            boolean on = value.isClamp15State();
            Consumer<Boolean> send;
            synchronized (this.lock) {
                if (on && !this.clamp15) {
                    this.armed = true;
                    this.offSeenSinceRequest = false;
                    this.armedAt = System.currentTimeMillis();
                    this.lastRequestAt = 0L;
                    this.requests = 0;
                    info("ignition on: armed");
                } else if (!on && this.clamp15) {
                    this.armed = false;
                    info("ignition off: disarmed");
                }
                this.clamp15 = on;
                send = decide();
            }
            fire(send);
        } catch (Throwable t) {
            error("onPower", t);
        }
    }

    /** Caller holds the lock. Returns the control to send OFF to, or null. */
    private Consumer<Boolean> decide() {
        if (!this.armed || this.state == null || this.ctrl == null) {
            return null;
        }
        long now = System.currentTimeMillis();
        long elapsed = now - this.armedAt;
        if (elapsed < 0L || elapsed > CLOCK_JUMP_MS) {
            this.armedAt = now;
            if (this.engineOn) {
                this.engineStartAt = now;
            }
            if (this.offSince >= 0L) {
                this.offSince = now;
            }
            this.lastRequestAt = 0L;
            elapsed = 0L;
            info("clock jump: timers restarted");
        }
        if (elapsed > WINDOW_MS) {
            this.armed = false;
            info("time window over: disarmed");
            return null;
        }
        if (!this.engineOn) {
            return null;
        }
        long settleAt = this.engineStartAt + SETTLE_MS;
        if (!this.state.booleanValue()) {
            if (now >= settleAt) {
                this.armed = false;
                info("start/stop reads off with the engine running: done for this ignition cycle");
            }
            return null;
        }
        if (this.offSince >= 0L && this.offSince < settleAt && now >= settleAt) {
            this.armed = false;
            info("start/stop stayed off through engine start and is now on: driver's choice, done");
            return null;
        }
        if (this.requests >= MAX_REQUESTS) {
            this.armed = false;
            info("start/stop still on after the maximum requests: giving up");
            return null;
        }
        if (this.requests > 0 && !this.offSeenSinceRequest) {
            long gap = now - this.lastRequestAt;
            if (gap >= 0L && gap < RETRY_GAP_MS) {
                return null;
            }
        }
        this.requests++;
        this.lastRequestAt = now;
        this.offSeenSinceRequest = false;
        info(new StringBuffer().append("start/stop reads on: requesting off, attempt ").append(this.requests).toString());
        return this.ctrl;
    }

    /** Called without the lock held, so the DSI call cannot deadlock with our callbacks. */
    private void fire(Consumer<Boolean> send) {
        if (send != null) {
            send.accept(Boolean.FALSE);
        }
    }

    private static void cancel(Subscription s) {
        if (s != null) {
            s.cancel();
        }
    }

    private void info(String msg) {
        try {
            this.log.log(LOG_INFO, new StringBuffer().append(TAG).append(msg).toString());
        } catch (Throwable ignored) {
        }
    }

    private void error(String where, Throwable t) {
        try {
            this.log.log(LOG_ERROR, new StringBuffer().append(TAG).append(where).append(" failed: ").append(String.valueOf(t)).toString());
        } catch (Throwable ignored) {
        }
    }
}
