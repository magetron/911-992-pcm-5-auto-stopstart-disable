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
 * Turns auto start/stop off once per ignition cycle, using the same request as
 * the A OFF button.
 *
 * Armed when the ignition comes on. Once the engine runs and start/stop reads
 * on, it sends "off", up to 4 times. When start/stop still reads off 20 s after
 * the engine started it's done, so the driver can turn it back on.
 *
 * Everything is caught in here so a bug can't take the HMI down.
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

    /** Call with the lock held. Returns where to send "off", or null. */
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

    /** Call without the lock, or this could deadlock with our own callbacks. */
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
