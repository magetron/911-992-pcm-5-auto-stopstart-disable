package de.audi.app.car.ui.adi.eco;

import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import de.audi.app.car.api.services.ICarEcoService;
import de.audi.app.car.api.sys.resources.eco.efficiencyassistance.IEcoEfficiencyAssistResource;
import de.audi.app.car.ui.common.IAppCarUiCoreService;
import de.audi.atip.log.LogChannel;
import de.audi.atip.utils.generics.Consumer;
import de.audi.atip.utils.reactive.observables.Subscription;
import de.audi.atip.utils.reactive.properties.ReadOnlyProperty;
import de.audi.mib.system.ISysServices;
import de.audi.mib.system.power.IPowerService;
import de.audi.mib.system.power.IPowerState;
import de.audi.mib.system.state.ICarState;

/** Desktop test of StartStopDefaultOff with simulated HMI services (run on a normal JVM). */
public class StartStopDefaultOffTest {

    static int failures = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) failures++;
    }

    /** Sticky property like the HMI's: subscribe() delivers the current value at once. */
    static class Prop implements InvocationHandler {
        final String name;
        Object value;
        final List subs = new ArrayList();
        Prop(String name, Object initial) { this.name = name; this.value = initial; }
        ReadOnlyProperty proxy() {
            return (ReadOnlyProperty) Proxy.newProxyInstance(StartStopDefaultOffTest.class.getClassLoader(), new Class[]{ReadOnlyProperty.class}, this);
        }
        void set(Object v) {
            value = v;
            Object[] copy = subs.toArray();
            for (int i = 0; i < copy.length; i++) ((Consumer) copy[i]).accept(v);
        }
        public Object invoke(Object p, Method m, Object[] a) {
            if (m.getName().equals("subscribe") && m.getParameterTypes()[0] == Consumer.class) {
                final Consumer c = (Consumer) a[0];
                subs.add(c);
                if (value != null) c.accept(value);
                return Proxy.newProxyInstance(StartStopDefaultOffTest.class.getClassLoader(), new Class[]{Subscription.class}, new InvocationHandler() {
                    public Object invoke(Object p2, Method m2, Object[] a2) {
                        if (m2.getName().equals("cancel")) { subs.remove(c); return null; }
                        throw new UnsupportedOperationException(m2.getName());
                    }
                });
            }
            if (m.getName().equals("get")) return value;
            if (m.getName().equals("toString")) return name;
            throw new UnsupportedOperationException(name + "." + m.getName());
        }
    }

    static Object stub(Class type, final String[] names, final Object[] results) {
        return Proxy.newProxyInstance(StartStopDefaultOffTest.class.getClassLoader(), new Class[]{type}, new InvocationHandler() {
            public Object invoke(Object p, Method m, Object[] a) {
                for (int i = 0; i < names.length; i++) if (names[i].equals(m.getName())) return results[i];
                throw new UnsupportedOperationException(m.getName());
            }
        });
    }

    static IPowerState power(boolean clamp15) {
        return (IPowerState) stub(IPowerState.class, new String[]{"isClamp15State", "toString"}, new Object[]{Boolean.valueOf(clamp15), "clamp15=" + clamp15});
    }

    /** One simulated car: engine either accepts the OFF request or ignores it. */
    static class Car {
        final Prop state = new Prop("startStop", null);
        final Prop engine = new Prop("engineRunning", Boolean.FALSE);
        final Prop powerState = new Prop("powerState", null);
        final List requests = new ArrayList();
        boolean engineAccepts = true;
        boolean ctrlThrows = false;
        IAppCarUiCoreService core;
        ICarEcoService eco;

        Car() {
            Consumer ctrl = new Consumer() {
                public void accept(Object v) {
                    requests.add(v);
                    if (ctrlThrows) throw new RuntimeException("simulated DSI failure");
                    if (engineAccepts) state.set(v);
                }
            };
            IEcoEfficiencyAssistResource ea = (IEcoEfficiencyAssistResource) stub(IEcoEfficiencyAssistResource.class,
                    new String[]{"startStop", "startStopCtrl"}, new Object[]{state.proxy(), ctrl});
            eco = (ICarEcoService) stub(ICarEcoService.class, new String[]{"efficiencyAssist"}, new Object[]{ea});
            ICarState cs = (ICarState) stub(ICarState.class, new String[]{"engineRunning"}, new Object[]{engine.proxy()});
            IPowerService ps = (IPowerService) stub(IPowerService.class, new String[]{"powerState"}, new Object[]{powerState.proxy()});
            ISysServices sys = (ISysServices) stub(ISysServices.class, new String[]{"carState", "power"}, new Object[]{cs, ps});
            core = (IAppCarUiCoreService) stub(IAppCarUiCoreService.class, new String[]{"getSysServices"}, new Object[]{sys});
        }
    }

    static class PrintLog extends LogChannel {
        PrintLog() { this.loglevel = Integer.MAX_VALUE; this.name = "test"; }
        public void log(int level, String msg, Object a, Object b, Object c, Object d, Object e, long l1, long l2, long l3, int flags, Throwable t) {
            System.out.println("        log " + level + ": " + msg);
        }
        public void log(int level, int msgId, Object a, Object b, Object c, Object d, Object e, long l1, long l2, long l3, int flags, Throwable t) {
            System.out.println("        log " + level + ": id " + msgId);
        }
        public int getCurrentLogThreshold() { return Integer.MAX_VALUE; }
    }

    static StartStopDefaultOff make() { return new StartStopDefaultOff(new PrintLog()); }

    static void setLong(StartStopDefaultOff d, String field, long v) throws Exception {
        java.lang.reflect.Field f = StartStopDefaultOff.class.getDeclaredField(field);
        f.setAccessible(true); f.setLong(d, v);
    }

    static long getLong(StartStopDefaultOff d, String field) throws Exception {
        java.lang.reflect.Field f = StartStopDefaultOff.class.getDeclaredField(field);
        f.setAccessible(true); return f.getLong(d);
    }

    /** Simulates time passing: moves every stored timestamp back by ms. */
    static void age(StartStopDefaultOff d, long ms) throws Exception {
        String[] fs = {"armedAt", "engineStartAt", "lastRequestAt"};
        for (int i = 0; i < fs.length; i++) setLong(d, fs[i], getLong(d, fs[i]) - ms);
        long off = getLong(d, "offSince");
        if (off >= 0) setLong(d, "offSince", off - ms);
    }

    public static void main(String[] args) throws Exception {
        System.out.println("A. HMI starts with ignition on, engine running, start/stop on; engine unit accepts");
        {
            Car car = new Car(); car.state.value = Boolean.TRUE; car.engine.value = Boolean.TRUE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            check(car.requests.size() == 1 && Boolean.FALSE.equals(car.requests.get(0)), "one OFF request sent");
            check(Boolean.FALSE.equals(car.state.value), "start/stop now off");
            age(d, 60000); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 1, "a minute later the driver turns it back on: left alone");
            car.engine.set(Boolean.FALSE); car.engine.set(Boolean.TRUE); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 1, "auto-stop/restart events later: still left alone");
        }
        System.out.println("A2. Normal start: ignition on, crank later; engine unit resets start/stop to on at crank");
        {
            Car car = new Car(); car.state.value = Boolean.FALSE; car.powerState.value = power(false);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            car.powerState.set(power(true)); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 0, "ignition on, engine not running: waits");
            car.engine.set(Boolean.TRUE);
            check(car.requests.size() == 1 && Boolean.FALSE.equals(car.state.value), "engine runs: OFF sent");
            car.state.set(Boolean.TRUE);
            check(car.requests.size() == 2 && Boolean.FALSE.equals(car.state.value), "engine unit flips it back on at once: OFF sent again (no gap needed after an off reading)");
            age(d, 30000); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 2, "after settling, driver turns it on: left alone");
        }
        System.out.println("A3. Engine-running event arrives before the engine unit's reset to on");
        {
            Car car = new Car(); car.state.value = Boolean.FALSE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            car.engine.set(Boolean.TRUE);
            check(car.requests.size() == 0, "engine runs, value still reads off: not done yet");
            age(d, 2000); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 1, "reset to on 2 s later: OFF sent");
        }
        System.out.println("B. Value reads off through engine start (engine unit kept it off)");
        {
            Car car = new Car(); car.state.value = Boolean.FALSE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            car.engine.set(Boolean.TRUE); age(d, 25000); car.engine.set(Boolean.TRUE); car.powerState.set(power(true));
            age(d, 60000); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 0, "driver turns it on later: left alone");
        }
        System.out.println("C. Engine unit ignores the request: repeats are spaced and capped at 4");
        {
            Car car = new Car(); car.engineAccepts = false; car.state.value = Boolean.TRUE; car.engine.value = Boolean.TRUE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            check(car.requests.size() == 1, "first request");
            car.state.set(Boolean.TRUE);
            check(car.requests.size() == 1, "no repeat within 3 s");
            for (int i = 2; i <= 4; i++) { age(d, 3100); car.state.set(Boolean.TRUE); }
            check(car.requests.size() == 4, "repeats 2 to 4, each after 3 s");
            age(d, 3100); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 4, "gives up after 4 requests");
        }
        System.out.println("C2. Something flips it straight back on every time: capped at 4");
        {
            Car car = new Car(); car.state.value = Boolean.TRUE; car.engine.value = Boolean.TRUE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            for (int i = 0; i < 10; i++) car.state.set(Boolean.TRUE);
            check(car.requests.size() == 4, "4 requests, then stops");
        }
        System.out.println("D. Time window: nothing after 10 minutes from ignition on");
        {
            Car car = new Car(); car.state.value = Boolean.FALSE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            age(d, 601000); car.engine.set(Boolean.TRUE); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 0, "no request after the window");
        }
        System.out.println("D2. Clock jumps (GPS time set after boot) restart the timers instead of ending them");
        {
            Car car = new Car(); car.state.value = Boolean.TRUE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            age(d, -86400000L); car.engine.set(Boolean.TRUE);
            check(car.requests.size() == 1, "clock went back a day: still sends");
            Car car2 = new Car(); car2.state.value = Boolean.TRUE; car2.powerState.value = power(true);
            StartStopDefaultOff d2 = make(); d2.setUp(car2.core, car2.eco);
            age(d2, 2L * 86400000L); car2.engine.set(Boolean.TRUE);
            check(car2.requests.size() == 1, "clock went forward two days: still sends");
        }
        System.out.println("E. Ignition off disarms, next ignition on re-arms");
        {
            Car car = new Car(); car.state.value = Boolean.TRUE; car.engine.value = Boolean.TRUE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            check(car.requests.size() == 1, "first drive: request");
            car.powerState.set(power(false)); car.engine.set(Boolean.FALSE);
            car.state.set(Boolean.TRUE);
            check(car.requests.size() == 1, "ignition off, value reads on: nothing");
            car.powerState.set(power(true)); car.engine.set(Boolean.TRUE);
            check(car.requests.size() == 2, "next ignition on and engine start: request");
        }
        System.out.println("F. Faults stay inside the class");
        {
            Car car = new Car(); car.ctrlThrows = true; car.state.value = Boolean.TRUE; car.engine.value = Boolean.TRUE; car.powerState.value = power(true);
            StartStopDefaultOff d = make();
            boolean escaped = false;
            try { d.setUp(car.core, car.eco); car.state.set(Boolean.TRUE); car.powerState.set(null); car.engine.set(null); car.state.set(null); } catch (Throwable t) { escaped = true; }
            check(!escaped, "DSI exception and null values do not escape");
            escaped = false;
            try { make().setUp(null, null); new StartStopDefaultOff(null).setUp(car.core, car.eco); } catch (Throwable t) { escaped = true; }
            check(!escaped, "null services and null log do not escape");
        }
        System.out.println("G. tearDown unsubscribes");
        {
            Car car = new Car(); car.state.value = Boolean.FALSE; car.powerState.value = power(true);
            StartStopDefaultOff d = make(); d.setUp(car.core, car.eco);
            d.tearDown();
            check(car.state.subs.isEmpty() && car.engine.subs.isEmpty() && car.powerState.subs.isEmpty(), "all three subscriptions cancelled");
            car.engine.set(Boolean.TRUE); car.state.set(Boolean.TRUE);
            check(car.requests.size() == 0, "no request after tearDown");
            d.setUp(car.core, car.eco);
            check(car.state.subs.size() == 1 && car.engine.subs.size() == 1 && car.powerState.subs.size() == 1, "set up again: one subscription each");
            check(car.requests.size() == 0, "eco service restart mid-cycle does not re-arm");
        }
        System.out.println(failures == 0 ? "ALL PASSED" : (failures + " FAILED"));
        System.exit(failures == 0 ? 0 : 1);
    }
}
