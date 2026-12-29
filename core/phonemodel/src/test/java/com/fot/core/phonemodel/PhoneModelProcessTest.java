package com.fot.core.phonemodel;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.robolectric.Shadows.shadowOf;

import android.app.Application;
import android.content.ComponentName;
import android.content.Intent;
import android.os.IBinder;
import android.os.Looper;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.IntConsumer;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.android.controller.ServiceController;

/** The way between FOT and the process of the model, with a runner that has no model. */
@RunWith(RobolectricTestRunner.class)
public class PhoneModelProcessTest {
    private static final ModelSetup SETUP = new ModelSetup("/m.litertlm", "/cache", true);

    /** Writes down what happens, and answers what the test told it. */
    private static final class Runner implements ModelRunner {
        final List<String> did = Collections.synchronizedList(new ArrayList<>());
        final CountDownLatch cancelled = new CountDownLatch(1);
        volatile boolean waits;
        volatile RuntimeException breaks;
        @Override public void prepare(ModelSetup s) { did.add("prepare"); }
        @Override public ModelAnswer ask(ModelSetup s, ModelQuestion q, IntConsumer characters) {
            did.add("ask " + q.user);
            if (breaks != null) throw breaks;
            if (waits) try { cancelled.await(20, TimeUnit.SECONDS); } catch (InterruptedException x) { throw new IllegalStateException(x); }
            characters.accept(12);
            return new ModelAnswer(ModelAnswer.State.DONE, (s.gpu ? "gpu " : "cpu ") + q.system + "|" + q.user + "|" + q.tools + q.turns + q.then + "|" + q.output, 321, 4_000, 7_000);
        }
        @Override public void cancel() { did.add("cancel"); cancelled.countDown(); }
        @Override public void close() { did.add("close"); }
    }

    private final Application app = RuntimeEnvironment.getApplication();
    private final Runner runner = new Runner();
    private final ExecutorService background = Executors.newSingleThreadExecutor();
    private final ComponentName name = new ComponentName(app, PhoneModelService.class);
    private ServiceController<PhoneModelService> service;

    @Before public void start() {
        PhoneModelService.runners = () -> runner;
        service = Robolectric.buildService(PhoneModelService.class).create();
        IBinder binder = service.get().onBind(new Intent());
        shadowOf(app).setComponentNameAndServiceForBindService(name, binder);
    }

    @After public void stop() {
        PhoneModelService.runners = LiteRtRunner::new;
        background.shutdownNow();
    }

    private static ModelQuestion question(String user, boolean more) { return new ModelQuestion("rules", user, "[]", "[turn]", "now", 640, more); }

    private <T> T wait(Callable<T> work) throws Exception { return wait(background.submit(work)); }
    private <T> T wait(Future<T> f) throws Exception {
        until(f::isDone);
        return f.get();
    }
    private interface Check { boolean now(); }
    private void until(Check c) throws Exception {
        long end = System.nanoTime() + 15_000_000_000L;
        while (!c.now()) {
            assertTrue("it takes too long: " + runner.did, System.nanoTime() < end);
            shadowOf(Looper.getMainLooper()).idle();
            Thread.sleep(5);
        }
    }

    @Test public void aQuestionGoesToTheProcessAndItsAnswerComesBack() throws Exception {
        PhoneModelClient client = new PhoneModelClient(app);
        List<Integer> written = Collections.synchronizedList(new ArrayList<>());
        ModelAnswer a = wait(() -> client.ask(SETUP, question("سڵاو", true), written::add));
        assertEquals(ModelAnswer.State.DONE, a.state);
        assertEquals("gpu rules|سڵاو|[][turn]now|640", a.text);
        assertEquals(321, a.tokens);
        assertEquals(4_000, a.loadMs);
        assertEquals(Collections.singletonList(12), written);
        until(() -> runner.did.contains("prepare"));
        // The next question goes the same way, and one that is alone prepares nothing.
        assertEquals("cpu rules|b|[][turn]now|640", wait(() -> client.ask(new ModelSetup("/m", "/c", false), question("b", false), n -> { })).text);
        assertEquals(List.of("ask سڵاو", "prepare", "ask b"), runner.did);
        assertTrue("it stays bound for the next question", shadowOf(app).getUnboundServiceConnections().isEmpty());
        shadowOf(Looper.getMainLooper()).idleFor(91, TimeUnit.SECONDS);
        assertEquals("then the memory is given back", 1, shadowOf(app).getUnboundServiceConnections().size());
        service.destroy();
        until(() -> runner.did.contains("close"));
        assertThrows(IllegalStateException.class, () -> client.ask(SETUP, question("main", false), n -> { }));
    }

    @Test public void theOwnerStopsAnAnswer() throws Exception {
        runner.waits = true;
        PhoneModelClient client = new PhoneModelClient(app);
        Future<ModelAnswer> f = background.submit(() -> client.ask(SETUP, question("long", true), n -> { }));
        until(() -> runner.did.contains("ask long"));
        client.cancel();
        assertEquals(ModelAnswer.State.STOPPED, wait(f).state);
        until(() -> runner.did.contains("cancel"));
        runner.waits = false;
        // The late answer of the stopped question is not the answer of the next one.
        assertEquals("gpu rules|next|[][turn]now|640", wait(() -> client.ask(SETUP, question("next", false), n -> { })).text);
        assertFalse(runner.did.contains("prepare"));
    }

    @Test public void aProcessThatDiesIsNoAnswer() throws Exception {
        runner.waits = true;
        PhoneModelClient client = new PhoneModelClient(app);
        Future<ModelAnswer> f = background.submit(() -> client.ask(SETUP, question("crash", true), n -> { }));
        until(() -> runner.did.contains("ask crash"));
        shadowOf(app).getBoundServiceConnections().get(0).onServiceDisconnected(name);
        assertEquals(ModelAnswer.State.DIED, wait(f).state);
        assertEquals("Android does not start it again by itself", 1, shadowOf(app).getUnboundServiceConnections().size());
        runner.cancelled.countDown();
        assertEquals(ModelAnswer.State.DONE, wait(() -> client.ask(SETUP, question("again", false), n -> { })).state);
    }

    @Test public void silenceEnds() throws Exception {
        runner.waits = true;
        PhoneModelClient client = new PhoneModelClient(app, 5_000);
        Future<ModelAnswer> f = background.submit(() -> client.ask(SETUP, question("hangs", true), n -> { }));
        until(() -> runner.did.contains("ask hangs"));
        shadowOf(Looper.getMainLooper()).idleFor(6, TimeUnit.SECONDS);
        assertEquals(ModelAnswer.State.SILENT, wait(f).state);
        runner.cancelled.countDown();
    }

    @Test public void problemsHaveNames() throws Exception {
        PhoneModelClient client = new PhoneModelClient(app);
        runner.breaks = new IllegalStateException("Input token ids are too long. Exceeding the maximum number of tokens allowed: 4348 >= 2048");
        assertEquals(ModelAnswer.State.TOO_LONG, wait(() -> client.ask(SETUP, question("a", true), n -> { })).state);
        runner.breaks = new IllegalStateException("Can not find OpenCL library on this device");
        ModelAnswer a = wait(() -> client.ask(SETUP, question("b", true), n -> { }));
        assertEquals(ModelAnswer.State.FAILED, a.state);
        assertEquals("IllegalStateException: Can not find OpenCL library on this device", a.text);
        assertFalse(runner.did.contains("prepare"));
        // Android can refuse to start the process.
        shadowOf(app).declareComponentUnbindable(name);
        assertEquals(ModelAnswer.State.FAILED, wait(() -> new PhoneModelClient(app).ask(SETUP, question("c", true), n -> { })).state);
        assertFalse("this computer is no phone", PhoneModelClient.supported());
    }
}
