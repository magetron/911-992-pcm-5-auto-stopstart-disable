package de.audi.app.car.ui.adi.eco;

import java.lang.reflect.Constructor;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.ArrayList;
import java.util.List;

import de.audi.app.car.api.services.ICarEcoService;
import de.audi.app.car.ui.common.IAppCarUiCoreService;
import de.audi.atip.log.LogChannel;
import de.audi.atip.utils.generics.Consumer;
import de.audi.atip.utils.reactive.observables.Subscription;

/**
 * Desktop test of the PATCHED stock classes: builds the real
 * EfficiencyAssistComponentADI with simulated services, starts the eco service
 * through its real listener and checks that "off" is requested. Run with the
 * built StartStopDefaultOff992.jar ahead of lsd.jar on the classpath.
 */
public class PatchedHmiTest {
    static int failures;
    static final List sent = new ArrayList();
    static boolean breakHook;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok   " : "  FAIL ") + what);
        if (!ok) failures++;
    }

    static class Prop {
        Object value;
        final List subs = new ArrayList();
        Prop(Object v) { value = v; }
        void set(Object v) {
            value = v;
            Object[] copy = subs.toArray();
            for (int i = 0; i < copy.length; i++) ((Consumer) copy[i]).accept(v);
        }
    }

    static final Prop startStop = new Prop(Boolean.TRUE);
    static final Prop engine = new Prop(Boolean.FALSE);
    static final Prop power = new Prop(null);

    /** Answers any interface call: known members get real behaviour, the rest another stub. */
    static Object stub(final Class type, final Object role) {
        if (type == void.class) return null;
        if (type == boolean.class) return Boolean.FALSE;
        if (type == int.class) return new Integer(0);
        if (type == long.class) return new Long(0);
        if (type == float.class) return new Float(0);
        if (type == String.class) return "";
        if (type == LogChannel.class) return new StartStopDefaultOffTest.PrintLog();
        if (!type.isInterface()) return null;
        return Proxy.newProxyInstance(PatchedHmiTest.class.getClassLoader(), new Class[]{type}, new InvocationHandler() {
            public Object invoke(Object self, Method m, Object[] a) {
                String n = m.getName();
                if (n.equals("toString")) return "stub " + type.getName();
                if (n.equals("hashCode")) return new Integer(System.identityHashCode(self));
                if (n.equals("equals")) return Boolean.valueOf(self == a[0]);
                if (role instanceof Prop) {
                    final Prop p = (Prop) role;
                    if (n.equals("get")) return p.value;
                    if (n.equals("subscribe") && a[0] instanceof Consumer) {
                        final Consumer c = (Consumer) a[0];
                        p.subs.add(c);
                        if (p.value != null) c.accept(p.value);
                        return Proxy.newProxyInstance(PatchedHmiTest.class.getClassLoader(), new Class[]{Subscription.class}, new InvocationHandler() {
                            public Object invoke(Object s, Method m2, Object[] a2) {
                                if (m2.getName().equals("cancel")) p.subs.remove(c);
                                return null;
                            }
                        });
                    }
                }
                if ("ctrl".equals(role) && n.equals("accept")) { sent.add(a[0]); return null; }
                if (n.equals("startStop")) return stub(m.getReturnType(), startStop);
                if (n.equals("startStopCtrl")) return stub(m.getReturnType(), "ctrl");
                if (n.equals("engineRunning")) return stub(m.getReturnType(), engine);
                if (n.equals("powerState")) return stub(m.getReturnType(), power);
                if (n.equals("carState") && breakHook) throw new IllegalStateException("simulated fault");
                if (n.equals("isClamp15State")) return Boolean.TRUE;
                return stub(m.getReturnType(), null);
            }
        });
    }

    public static void main(String[] args) throws Exception {
        String from = EfficiencyAssistComponentADI.class.getProtectionDomain().getCodeSource().getLocation().toString();
        check(from.endsWith("StartStopDefaultOff992.jar"), "component comes from the built jar");
        power.value = stub(Class.forName("de.audi.mib.system.power.IPowerState"), null);
        IAppCarUiCoreService core = (IAppCarUiCoreService) stub(IAppCarUiCoreService.class, null);
        EfficiencyAssistComponentADI component = new EfficiencyAssistComponentADI(core);
        check(true, "patched component verifies and constructs");

        Class listenerClass = Class.forName("de.audi.app.car.ui.adi.eco.EfficiencyAssistComponentADI$1");
        Constructor ctor = listenerClass.getDeclaredConstructors()[0];
        ctor.setAccessible(true);
        Object[] init = new Object[ctor.getParameterTypes().length];
        for (int i = 0; i < init.length; i++) {
            Class t = ctor.getParameterTypes()[i];
            init[i] = t == EfficiencyAssistComponentADI.class ? component : stub(t, null);
        }
        Object listener = ctor.newInstance(init);
        Method started = listenerClass.getMethod("serviceStarted", new Class[]{ICarEcoService.class});
        Method stopped = listenerClass.getMethod("serviceStopped", new Class[0]);
        started.setAccessible(true);
        stopped.setAccessible(true);
        ICarEcoService eco = (ICarEcoService) stub(ICarEcoService.class, null);

        int before = startStop.subs.size();
        started.invoke(listener, new Object[]{eco});
        check(startStop.subs.size() > before, "service start subscribes");
        check(engine.subs.size() == 1, "hook ran: engine state subscribed once");
        check(sent.isEmpty(), "nothing requested before the engine runs");
        engine.set(Boolean.TRUE);
        check(sent.size() == 1 && Boolean.FALSE.equals(sent.get(0)), "engine start: exactly one OFF request");
        startStop.set(Boolean.FALSE);
        check(sent.size() == 1, "no further request once it reads off");
        stopped.invoke(listener, new Object[0]);
        check(engine.subs.isEmpty(), "service stop removes our subscriptions");

        breakHook = true;
        boolean escaped = false;
        try {
            started.invoke(listener, new Object[]{eco});
            stopped.invoke(listener, new Object[0]);
        } catch (Throwable t) {
            escaped = true;
        }
        check(!escaped, "a fault in our code does not reach the stock HMI code");

        System.out.println(failures == 0 ? "ALL PASSED" : failures + " FAILED");
        System.exit(failures == 0 ? 0 : 1);
    }
}
