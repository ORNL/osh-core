/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

Copyright (C) 2026 Sensia Software LLC. All Rights Reserved.

******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.system;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.sensorhub.api.ISensorHub;
import org.sensorhub.api.command.CommandData;
import org.sensorhub.api.command.CommandEvent;
import org.sensorhub.api.command.CommandStatus;
import org.sensorhub.api.command.ICommandData;
import org.sensorhub.api.command.ICommandStatus;
import org.sensorhub.api.command.ICommandStatus.CommandStatusCode;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.database.IObsSystemDatabase;
import org.sensorhub.api.datastore.feature.FeatureKey;
import org.sensorhub.api.event.EventUtils;
import org.sensorhub.api.sensor.SensorConfig;
import org.sensorhub.impl.SensorHub;
import org.sensorhub.impl.sensor.FakeSensor;
import org.sensorhub.impl.sensor.FakeSensorControl1;
import org.sensorhub.impl.system.wrapper.SystemWrapper;
import org.vast.data.TextEncodingImpl;
import org.vast.sensorML.SMLHelper;
import org.vast.swe.SWEHelper;
import net.opengis.swe.v20.DataRecord;


public class TestCommandStreamTransactionHandler
{
    ISensorHub hub;
    IObsSystemDatabase stateDb;


    @Before
    public void init() throws Exception
    {
        hub = new SensorHub();
        hub.start();
        stateDb = hub.getSystemDriverRegistry().getSystemStateDatabase();
    }


    @After
    public void cleanup()
    {
        if (hub != null)
            hub.stop();
    }


    private CommandStreamTransactionHandler createStandaloneCommandStream(String sysUID, String inputName) throws Exception
    {
        var txn = new SystemDatabaseTransactionHandler(hub.getEventBus(), stateDb);
        var sml = new SMLHelper();
        var sysHandler = txn.addSystem(new SystemWrapper(sml.createPhysicalSystem()
            .uniqueID(sysUID)
            .name("Offline Test System " + sysUID)
            .build()));

        var swe = new SWEHelper();
        DataRecord cmdRec = swe.createRecord()
            .name(inputName)
            .label("Test Command")
            .addField("action", swe.createText())
            .build();

        return sysHandler.addOrUpdateCommandStream(inputName, cmdRec, new TextEncodingImpl());
    }


    private ICommandData buildCommand(CommandStreamTransactionHandler csHandler, String action)
    {
        var block = csHandler.getCommandStreamInfo().getRecordStructure().createDataBlock();
        block.setStringValue(0, action);
        return new CommandData.Builder()
            .withCommandStream(csHandler.getCommandStreamKey().getInternalID())
            .withSender("junit")
            .withParams(block)
            .build();
    }


    private void waitForSubscriberCount(String topic, int expected, long timeoutMs) throws InterruptedException
    {
        long deadline = System.currentTimeMillis() + timeoutMs;
        while (hub.getEventBus().getNumberOfSubscribers(topic) != expected && System.currentTimeMillis() < deadline)
            Thread.sleep(10);
    }


    @Test
    public void testRejectsImmediatelyWhenDatabaseTxHandlerHasNoSubscribers() throws Exception
    {
        var csHandler = createStandaloneCommandStream("urn:test:offline:lane01", "adjudicate");
        var statusTopic = EventUtils.getCommandStatusTopicID(csHandler.getCommandStreamInfo());

        // Obtain handler through plain SystemDatabaseTransactionHandler (same path as ConSys CommandHandler)
        var dbTx = new SystemDatabaseTransactionHandler(hub.getEventBus(), stateDb);
        var lookupHandler = dbTx.getCommandStreamHandler(csHandler.getCommandStreamKey().getInternalID());
        assertNotNull(lookupHandler);

        var cmd = buildCommand(lookupHandler, "CLEAR");
        long t0 = System.nanoTime();
        var status = lookupHandler.submitCommand(101L, cmd, 10, TimeUnit.SECONDS).get(5, TimeUnit.SECONDS);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);

        assertEquals(CommandStatusCode.REJECTED, status.getStatusCode());
        assertEquals(BigId.NONE, status.getCommandID());
        assertTrue("Expected fast rejection < 200ms, got " + elapsedMs + "ms", elapsedMs < 200L);

        waitForSubscriberCount(statusTopic, 0, 2000L);
        assertEquals("Status subscription leaked after immediate rejection",
            0, hub.getEventBus().getNumberOfSubscribers(statusTopic));
    }


    @Test
    public void testDeliversCommandsWhenRemoteReceiverConnectedViaConnectCommandReceiver() throws Exception
    {
        var csHandler = createStandaloneCommandStream("urn:test:remote:lane02", "adjudicate");
        var dataTopic = EventUtils.getCommandDataTopicID(csHandler.getCommandStreamInfo());

        // Connect a remote command receiver via a separate SystemDatabaseTransactionHandler
        var receiverTx = new SystemDatabaseTransactionHandler(hub.getEventBus(), stateDb);
        var receiverHandler = receiverTx.getCommandStreamHandler(csHandler.getCommandStreamKey().getInternalID());
        var receivedCmd = new AtomicReference<ICommandData>();
        var receiverSub = new AtomicReference<Subscription>();
        var subscribedLatch = new CountDownLatch(1);

        receiverHandler.connectCommandReceiver(new Subscriber<CommandEvent>() {
            @Override
            public void onSubscribe(Subscription sub)
            {
                receiverSub.set(sub);
                sub.request(Long.MAX_VALUE);
                subscribedLatch.countDown();
            }

            @Override
            public void onNext(CommandEvent event)
            {
                receivedCmd.set(event.getCommand());
                receiverHandler.sendStatus(
                    event.getCorrelationID(),
                    CommandStatus.completed(event.getCommand().getID()));
            }

            @Override
            public void onError(Throwable throwable)
            {
            }

            @Override
            public void onComplete()
            {
            }
        });
        assertTrue(subscribedLatch.await(5, TimeUnit.SECONDS));
        assertEquals(1, hub.getEventBus().getNumberOfSubscribers(dataTopic));

        // Submit through another SystemDatabaseTransactionHandler (like ConSys readOnlyTxHandler)
        var submitTx = new SystemDatabaseTransactionHandler(hub.getEventBus(), stateDb);
        var submitHandler = submitTx.getCommandStreamHandler(csHandler.getCommandStreamKey().getInternalID());

        var status = submitHandler.submitCommand(202L, buildCommand(submitHandler, "APPROVE"), 5, TimeUnit.SECONDS)
            .get(5, TimeUnit.SECONDS);

        assertEquals(CommandStatusCode.COMPLETED, status.getStatusCode());
        assertNotNull(receivedCmd.get());
        assertNotEquals(BigId.NONE, status.getCommandID());
        assertEquals(receivedCmd.get().getID(), status.getCommandID());

        // Disconnect receiver and verify subsequent command rejects immediately
        receiverSub.get().cancel();
        waitForSubscriberCount(dataTopic, 0, 2000L);
        assertEquals(0, hub.getEventBus().getNumberOfSubscribers(dataTopic));

        long t0 = System.nanoTime();
        var rejectedStatus = submitHandler.submitCommand(203L, buildCommand(submitHandler, "APPROVE"), 10, TimeUnit.SECONDS)
            .get(5, TimeUnit.SECONDS);
        long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertEquals(CommandStatusCode.REJECTED, rejectedStatus.getStatusCode());
        assertTrue("Expected fast rejection after disconnect < 200ms, got " + elapsedMs + "ms", elapsedMs < 200L);
    }


    @Test
    public void testSubmitCommandFutureEarlyCancelBeforeOnSubscribeIsNullSafeAndDoesNotLeak() throws Exception
    {
        var baseHandler = createStandaloneCommandStream("urn:test:cancel:lane03", "adjudicate");
        var capturedSubscriber = new AtomicReference<Subscriber<ICommandStatus>>();

        // Subclass delays status subscription delivery so future.cancel() executes before onSubscribe()
        var delayedHandler = new CommandStreamTransactionHandler(
            baseHandler.getCommandStreamKey(),
            baseHandler.getCommandStreamInfo(),
            baseHandler.rootHandler)
        {
            @Override
            public void submitCommand(long correlationID, ICommandData cmd, Subscriber<ICommandStatus> subscriber)
            {
                capturedSubscriber.set(subscriber);
            }
        };

        var future = delayedHandler.submitCommand(303L, buildCommand(baseHandler, "HOLD"), 10, TimeUnit.SECONDS);
        assertNotNull(capturedSubscriber.get());

        // Must be null-safe before onSubscribe has run
        assertTrue(future.cancel(true));
        assertTrue(future.isCancelled());

        var cancelCalls = new AtomicInteger();
        var requestCalls = new AtomicInteger();
        capturedSubscriber.get().onSubscribe(new Subscription() {
            @Override
            public void request(long n)
            {
                requestCalls.incrementAndGet();
            }

            @Override
            public void cancel()
            {
                cancelCalls.incrementAndGet();
            }
        });

        assertEquals("Late onSubscribe must immediately cancel subscription", 1, cancelCalls.get());
        assertEquals("Late onSubscribe must not request items after cancel", 0, requestCalls.get());

        // Also verify real EventBus subscription cleanup when cancelling an in-flight command future
        var statusTopic = EventUtils.getCommandStatusTopicID(baseHandler.getCommandStreamInfo());
        var receiverSub = new AtomicReference<Subscription>();
        var recvReady = new CountDownLatch(1);
        baseHandler.connectCommandReceiver(new Subscriber<CommandEvent>() {
            @Override
            public void onSubscribe(Subscription sub)
            {
                receiverSub.set(sub);
                sub.request(Long.MAX_VALUE);
                recvReady.countDown();
            }

            @Override
            public void onNext(CommandEvent item)
            {
                // Intentionally never ACK so the status future stays pending
            }

            @Override
            public void onError(Throwable throwable)
            {
            }

            @Override
            public void onComplete()
            {
            }
        }, 30_000L);
        assertTrue(recvReady.await(5, TimeUnit.SECONDS));

        try
        {
            var pendingFuture = baseHandler.submitCommand(304L, buildCommand(baseHandler, "WAIT"), 30, TimeUnit.SECONDS);
            assertTrue(pendingFuture.cancel(true));
            assertTrue(pendingFuture.isCancelled());

            // Only the receiver's own statusSub should remain (1); submitCommand's subscriber must be gone
            waitForSubscriberCount(statusTopic, 1, 2000L);
            assertEquals("Status subscriber leaked after future.cancel()",
                1, hub.getEventBus().getNumberOfSubscribers(statusTopic));
        }
        finally
        {
            if (receiverSub.get() != null)
                receiverSub.get().cancel();
        }
    }


    @Test
    public void testSystemDriverTransactionHandlerHonorsCommandAckTimeoutMs() throws Exception
    {
        // 1. Direct verification of default, custom, and clamped ACK timeouts passed to connectCommandReceiver
        var csBase = createStandaloneCommandStream("urn:test:ack:direct", "ctrl");
        var capturedTimeout = new AtomicLong(-1L);
        var spyCsHandler = new CommandStreamTransactionHandler(
            csBase.getCommandStreamKey(),
            csBase.getCommandStreamInfo(),
            csBase.rootHandler)
        {
            @Override
            public void connectCommandReceiver(Subscriber<CommandEvent> subscriber, long ackTimeout)
            {
                capturedTimeout.set(ackTimeout);
            }
        };

        var driverHandler = new SystemDriverTransactionHandler(
            new FeatureKey(BigId.fromLong(0, 1L)),
            "urn:test:ack:direct",
            null,
            csBase.rootHandler,
            Runnable::run);

        FakeSensor dummySensor = new FakeSensor();
        dummySensor.setConfiguration(new SensorConfig());
        dummySensor.init();

        // Default is 5000 ms
        var defaultCtrl = new FakeSensorControl1(dummySensor, "defaultCtrl");
        assertEquals(5000L, defaultCtrl.getCommandAckTimeoutMs());
        driverHandler.connectControlInput(defaultCtrl, spyCsHandler);
        assertEquals(5000L, capturedTimeout.get());

        // Custom longer timeout (e.g. 25s for cold archive adjudication) is passed verbatim
        var longTimeoutCtrl = new FakeSensorControl1(dummySensor, "longCtrl") {
            @Override
            public long getCommandAckTimeoutMs()
            {
                return 25_000L;
            }
        };
        driverHandler.connectControlInput(longTimeoutCtrl, spyCsHandler);
        assertEquals(25_000L, capturedTimeout.get());

        // Sub-1000 ms timeout is clamped to 1000 ms
        var clampedCtrl = new FakeSensorControl1(dummySensor, "clampedCtrl") {
            @Override
            public long getCommandAckTimeoutMs()
            {
                return 200L;
            }
        };
        driverHandler.connectControlInput(clampedCtrl, spyCsHandler);
        assertEquals(1000L, capturedTimeout.get());

        // 2. End-to-end verification through SystemDriverRegistry:
        //    a control input with getCommandAckTimeoutMs() = 1000 ms emits PENDING well before the 5000 ms default
        FakeSensor liveSensor = new FakeSensor();
        liveSensor.setConfiguration(new SensorConfig());
        liveSensor.init();
        var neverCompletingFastTimeoutCtrl = new FakeSensorControl1(liveSensor, "fastPending") {
            @Override
            public long getCommandAckTimeoutMs()
            {
                return 1000L;
            }

            @Override
            public CompletableFuture<ICommandStatus> submitCommand(ICommandData command)
            {
                return new CompletableFuture<>();
            }
        };
        var slowButExtendedTimeoutCtrl = new FakeSensorControl1(liveSensor, "extendedAck") {
            @Override
            public long getCommandAckTimeoutMs()
            {
                return 3500L;
            }

            @Override
            public CompletableFuture<ICommandStatus> submitCommand(ICommandData command)
            {
                return CompletableFuture.supplyAsync(() -> {
                    try
                    {
                        Thread.sleep(1300L);
                    }
                    catch (InterruptedException e)
                    {
                        Thread.currentThread().interrupt();
                    }
                    return CommandStatus.completed(command.getID());
                });
            }
        };
        liveSensor.setControlInterfaces(neverCompletingFastTimeoutCtrl, slowButExtendedTimeoutCtrl);
        hub.getSystemDriverRegistry().register(liveSensor).join();

        var dbTx = new SystemDatabaseTransactionHandler(hub.getEventBus(), stateDb);
        var fastCs = dbTx.getCommandStreamHandler(liveSensor.getUniqueIdentifier(), "fastPending");
        var slowCs = dbTx.getCommandStreamHandler(liveSensor.getUniqueIdentifier(), "extendedAck");
        assertNotNull(fastCs);
        assertNotNull(slowCs);

        var fastCmdBlock = fastCs.getCommandStreamInfo().getRecordStructure().createDataBlock();
        fastCmdBlock.setDoubleValue(0, 1.0);
        fastCmdBlock.setStringValue(1, "LOW");
        var fastCmd = new CommandData.Builder()
            .withCommandStream(fastCs.getCommandStreamKey().getInternalID())
            .withSender("junit")
            .withParams(fastCmdBlock)
            .build();

        long t0 = System.nanoTime();
        var pendingStatus = fastCs.submitCommand(401L, fastCmd, 4, TimeUnit.SECONDS).get(4, TimeUnit.SECONDS);
        long pendingElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - t0);
        assertEquals(CommandStatusCode.PENDING, pendingStatus.getStatusCode());
        assertTrue("Expected PENDING around ~1s (< 3000ms), got " + pendingElapsedMs + "ms", pendingElapsedMs < 3000L);

        var slowCmdBlock = slowCs.getCommandStreamInfo().getRecordStructure().createDataBlock();
        slowCmdBlock.setDoubleValue(0, 2.0);
        slowCmdBlock.setStringValue(1, "HIGH");
        var slowCmd = new CommandData.Builder()
            .withCommandStream(slowCs.getCommandStreamKey().getInternalID())
            .withSender("junit")
            .withParams(slowCmdBlock)
            .build();

        var completedStatus = slowCs.submitCommand(402L, slowCmd, 5, TimeUnit.SECONDS).get(5, TimeUnit.SECONDS);
        assertEquals("Extended ACK timeout must prevent premature PENDING",
            CommandStatusCode.COMPLETED, completedStatus.getStatusCode());

        assertFalse(pendingStatus.getCommandID().equals(BigId.NONE));
        hub.getSystemDriverRegistry().unregister(liveSensor).join();
    }
}
