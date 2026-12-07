/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

Copyright (C) 2026 Sensia Software LLC. All Rights Reserved.

******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.service.consys;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNotSame;
import static org.junit.Assert.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.util.Collections;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Flow.Subscriber;
import java.util.concurrent.Flow.Subscription;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.ScheduledThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import javax.servlet.AsyncContext;
import javax.servlet.AsyncEvent;
import javax.servlet.AsyncListener;
import javax.servlet.ServletOutputStream;
import javax.servlet.WriteListener;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.Test;
import org.sensorhub.api.command.CommandData;
import org.sensorhub.api.command.CommandEvent;
import org.sensorhub.api.command.ICommandData;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.datastore.DataStoreException;
import org.sensorhub.api.event.EventUtils;
import org.sensorhub.impl.SensorHub;
import org.sensorhub.impl.service.HttpServerConfig;
import org.sensorhub.impl.service.consys.RestApiServlet.ResourcePermissions;
import org.sensorhub.impl.service.consys.resource.RequestContext;
import org.sensorhub.impl.service.consys.task.CommandHandler;
import org.sensorhub.impl.service.consys.task.CommandHandler.CommandHandlerContextData;
import org.sensorhub.impl.system.SystemDatabaseTransactionHandler;
import org.sensorhub.impl.system.wrapper.SystemWrapper;
import org.sensorhub.utils.NamedThreadFactory;
import org.slf4j.LoggerFactory;
import org.vast.data.TextEncodingImpl;
import org.vast.sensorML.SMLHelper;
import org.vast.swe.SWEHelper;


public class TestConSysCommandPoolIsolation
{
    @Test
    public void readGetAndHeadRequestsRemainResponsiveWhileWritePoolIsOccupied() throws Exception
    {
        var readPool = new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("TestRead-Pool"));
        var writePool = new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("TestWrite-Pool"));
        readPool.setRemoveOnCancelPolicy(true);
        writePool.setRemoveOnCancelPolicy(true);

        var postStarted = new CountDownLatch(1);
        var releasePost = new CountDownLatch(1);
        var postFinished = new CountDownLatch(1);

        try
        {
            var servlet = new DualPoolTestServlet(readPool, writePool);

            // Occupy the single write-pool worker with a slow POST
            var postHandle = new MockAsyncHandle("POST", "/sensorhub/api/controlstreams/1/commands");
            var postThreadName = new AtomicReference<String>();
            servlet.invokeDispatch(postHandle.request, postHandle.response, ctx -> {
                postThreadName.set(Thread.currentThread().getName());
                postStarted.countDown();
                releasePost.await(10, TimeUnit.SECONDS);
                postFinished.countDown();
            });
            assertTrue("Blocking POST never started", postStarted.await(5, TimeUnit.SECONDS));
            assertTrue("POST should run on write pool", postThreadName.get().startsWith("TestWrite-Pool"));

            // Queue additional mutating methods (PUT, PATCH, DELETE) on the saturated write pool
            var putRan = new AtomicBoolean(false);
            var patchRan = new AtomicBoolean(false);
            var deleteRan = new AtomicBoolean(false);
            var putHandle = new MockAsyncHandle("PUT", "/sensorhub/api/systems/1");
            var patchHandle = new MockAsyncHandle("PATCH", "/sensorhub/api/systems/1");
            var deleteHandle = new MockAsyncHandle("DELETE", "/sensorhub/api/systems/1");
            servlet.invokeDispatch(putHandle.request, putHandle.response, ctx -> putRan.set(true));
            servlet.invokeDispatch(patchHandle.request, patchHandle.response, ctx -> patchRan.set(true));
            servlet.invokeDispatch(deleteHandle.request, deleteHandle.response, ctx -> deleteRan.set(true));
            assertEquals("PUT/PATCH/DELETE must queue on writePool", 3, writePool.getQueue().size());

            // While writePool is completely blocked, GET and HEAD requests must finish promptly on readPool
            int readCount = 6;
            var readsCompleted = new CountDownLatch(readCount);
            var readPoolMatches = new AtomicInteger();
            for (int i = 0; i < readCount; i++)
            {
                String method = (i % 2 == 0) ? "GET" : "HEAD";
                var readHandle = new MockAsyncHandle(method, "/sensorhub/api/observations");
                servlet.invokeDispatch(readHandle.request, readHandle.response, ctx -> {
                    if (Thread.currentThread().getName().startsWith("TestRead-Pool"))
                        readPoolMatches.incrementAndGet();
                    readsCompleted.countDown();
                });
            }

            assertTrue("GET/HEAD reads starved while write pool was blocked",
                readsCompleted.await(2, TimeUnit.SECONDS));
            assertEquals("All GET/HEAD requests must run on readPool", readCount, readPoolMatches.get());
            assertFalse("Write pool mutations should still be blocked behind the slow POST",
                putRan.get() || patchRan.get() || deleteRan.get());

            // Release the blocking POST and let queued writes finish cleanly
            releasePost.countDown();
            assertTrue(postFinished.await(5, TimeUnit.SECONDS));
            writePool.shutdown();
            readPool.shutdown();
            assertTrue(writePool.awaitTermination(5, TimeUnit.SECONDS));
            assertTrue(readPool.awaitTermination(5, TimeUnit.SECONDS));
            assertTrue(putRan.get());
            assertTrue(patchRan.get());
            assertTrue(deleteRan.get());
        }
        finally
        {
            releasePost.countDown();
            writePool.shutdownNow();
            readPool.shutdownNow();
        }
    }


    @Test
    public void asyncTimeoutCancelsBlockedCommandWaitWithoutInterruptingPlainWrites() throws Exception
    {
        var hub = new SensorHub();
        hub.start();
        var readPool = new ScheduledThreadPoolExecutor(1, new NamedThreadFactory("TestRead-Pool"));
        var writePool = new ScheduledThreadPoolExecutor(2, new NamedThreadFactory("TestWrite-Pool"));
        readPool.setRemoveOnCancelPolicy(true);
        writePool.setRemoveOnCancelPolicy(true);

        var receiverSub = new AtomicReference<Subscription>();
        var dbWriteStarted = new CountDownLatch(1);
        var releaseDbWrite = new CountDownLatch(1);
        var dbWriteFinished = new CountDownLatch(1);
        var dbWriteWasInterrupted = new AtomicBoolean(false);

        try
        {
            var stateDb = hub.getSystemDriverRegistry().getSystemStateDatabase();
            var tx = new SystemDatabaseTransactionHandler(hub.getEventBus(), stateDb);
            var sml = new SMLHelper();
            var sysHandler = tx.addSystem(new SystemWrapper(sml.createPhysicalSystem()
                .uniqueID("urn:test:timeout:lane01")
                .name("Timeout Test Lane")
                .build()));

            var swe = new SWEHelper();
            var cmdRec = swe.createRecord()
                .name("adjudicate")
                .addField("action", swe.createText())
                .build();
            var csHandler = sysHandler.addOrUpdateCommandStream("adjudicate", cmdRec, new TextEncodingImpl());
            var statusTopic = EventUtils.getCommandStatusTopicID(csHandler.getCommandStreamInfo());

            // Connect a silent receiver that never ACKs so CommandHandler.addEntry blocks on submitCommand().get()
            var recvReady = new CountDownLatch(1);
            var cmdDelivered = new CountDownLatch(1);
            csHandler.connectCommandReceiver(new Subscriber<CommandEvent>() {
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
                    cmdDelivered.countDown();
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

            var handlerCtx = new HandlerContext(stateDb, stateDb, hub.getEventBus(), hub.getIdEncoders(), new CurieResolver());
            var cmdHandler = new ExposedCommandHandler(handlerCtx, readPool, new ResourcePermissions());
            var servlet = new DualPoolTestServlet(readPool, writePool);

            // 1. In-flight CommandHandler.addEntry blocked on submitCommand().get() must unwind promptly on onTimeout
            var cmdHandle = new MockAsyncHandle("POST", "/sensorhub/api/controlstreams/1/commands");
            var cmdExited = new CountDownLatch(1);
            var cmdFailure = new AtomicReference<Throwable>();

            servlet.invokeDispatch(cmdHandle.request, cmdHandle.response, ctx -> {
                ctx.setRequestTimeout(30_000L);
                var data = new CommandHandlerContextData();
                data.streamID = csHandler.getCommandStreamKey().getInternalID();
                data.csInfo = csHandler.getCommandStreamInfo();
                data.dsHandler = tx.getCommandStreamHandler(data.streamID);
                ctx.setData(data);

                var block = cmdRec.createDataBlock();
                block.setStringValue(0, "CLEAR");
                var cmd = new CommandData.Builder()
                    .withCommandStream(data.streamID)
                    .withSender("junit")
                    .withParams(block)
                    .build();

                try
                {
                    cmdHandler.invokeAddEntry(ctx, cmd);
                }
                catch (Throwable t)
                {
                    cmdFailure.set(t);
                    throw t;
                }
                finally
                {
                    cmdExited.countDown();
                }
            });

            assertTrue("Command was not delivered to receiver", cmdDelivered.await(5, TimeUnit.SECONDS));

            // Fire Jetty async timeout while worker thread is blocked in cmdFuture.get()
            cmdHandle.fireTimeout();

            assertTrue("CommandHandler worker thread stayed blocked after async timeout",
                cmdExited.await(2, TimeUnit.SECONDS));
            assertEquals(HttpServletResponse.SC_SERVICE_UNAVAILABLE, cmdHandle.status.get());
            assertEquals(1, cmdHandle.completeCalls.get());
            assertNotNull("Expected CancellationException/IllegalStateException unwinding addEntry", cmdFailure.get());

            // Wait for status subscriber to be cleaned up (only the receiver's statusSub = 1 should remain)
            long deadline = System.currentTimeMillis() + 2000L;
            while (hub.getEventBus().getNumberOfSubscribers(statusTopic) != 1 && System.currentTimeMillis() < deadline)
                Thread.sleep(10);
            assertEquals("Status subscription leaked after async timeout",
                1, hub.getEventBus().getNumberOfSubscribers(statusTopic));

            // 2. Non-command mutating POST (representing a non-interruptible DB write) must NOT be interrupted on timeout
            var dbWriteHandle = new MockAsyncHandle("POST", "/sensorhub/api/observations");
            servlet.invokeDispatch(dbWriteHandle.request, dbWriteHandle.response, ctx -> {
                dbWriteStarted.countDown();
                try
                {
                    releaseDbWrite.await(5, TimeUnit.SECONDS);
                }
                catch (InterruptedException e)
                {
                    dbWriteWasInterrupted.set(true);
                    Thread.currentThread().interrupt();
                }
                finally
                {
                    dbWriteFinished.countDown();
                }
            });
            assertTrue(dbWriteStarted.await(5, TimeUnit.SECONDS));
            dbWriteHandle.fireTimeout();
            Thread.sleep(100L);
            assertFalse("Non-interruptible DB write POST must not be interrupted on async timeout",
                dbWriteWasInterrupted.get());
            releaseDbWrite.countDown();
            assertTrue(dbWriteFinished.await(5, TimeUnit.SECONDS));
            assertFalse(dbWriteWasInterrupted.get());

            // 3. Direct thread interruption during CommandHandler.addEntry must cancel cmdFuture in finally
            var interruptedDelivered = new CountDownLatch(1);
            var secondCmdExited = new CountDownLatch(1);
            var secondCmdFailure = new AtomicReference<Throwable>();
            var secondHandle = new MockAsyncHandle("POST", "/sensorhub/api/controlstreams/1/commands");

            var workerThread = new Thread(() -> {
                var ctx = new RequestContext(servlet, secondHandle.request, secondHandle.response);
                ctx.setRequestTimeout(30_000L);
                var data = new CommandHandlerContextData();
                data.streamID = csHandler.getCommandStreamKey().getInternalID();
                data.csInfo = csHandler.getCommandStreamInfo();
                data.dsHandler = tx.getCommandStreamHandler(data.streamID);
                ctx.setData(data);

                var block = cmdRec.createDataBlock();
                block.setStringValue(0, "CLEAR2");
                var cmd = new CommandData.Builder()
                    .withCommandStream(data.streamID)
                    .withSender("junit")
                    .withParams(block)
                    .build();
                interruptedDelivered.countDown();
                try
                {
                    cmdHandler.invokeAddEntry(ctx, cmd);
                }
                catch (Throwable t)
                {
                    secondCmdFailure.set(t);
                }
                finally
                {
                    secondCmdExited.countDown();
                }
            }, "TestInterrupt-CommandWorker");
            workerThread.start();
            assertTrue(interruptedDelivered.await(5, TimeUnit.SECONDS));

            // Wait until status subscriber is attached (1 receiver statusSub + 1 submitCommand statusSub = 2)
            long attachDeadline = System.currentTimeMillis() + 2000L;
            while (hub.getEventBus().getNumberOfSubscribers(statusTopic) < 2 && System.currentTimeMillis() < attachDeadline)
                Thread.sleep(10);
            assertEquals(2, hub.getEventBus().getNumberOfSubscribers(statusTopic));

            workerThread.interrupt();
            assertTrue("Interrupted CommandHandler worker thread did not exit promptly",
                secondCmdExited.await(2, TimeUnit.SECONDS));
            assertNotNull(secondCmdFailure.get());

            long cleanupDeadline = System.currentTimeMillis() + 2000L;
            while (hub.getEventBus().getNumberOfSubscribers(statusTopic) != 1 && System.currentTimeMillis() < cleanupDeadline)
                Thread.sleep(10);
            assertEquals("Status subscription leaked after thread interruption",
                1, hub.getEventBus().getNumberOfSubscribers(statusTopic));
        }
        finally
        {
            releaseDbWrite.countDown();
            if (receiverSub.get() != null)
                receiverSub.get().cancel();
            writePool.shutdownNow();
            readPool.shutdownNow();
            hub.stop();
        }
    }


    @Test
    public void conSysApiServiceCreatesIsolatedWritePoolAndShutsDownGracefully() throws Exception
    {
        var hub = new SensorHub();
        hub.start();
        try
        {
            var moduleRegistry = hub.getModuleRegistry();
            var httpConfig = new HttpServerConfig();
            httpConfig.httpPort = 0; // ephemeral port
            moduleRegistry.loadModule(httpConfig, 10_000L);

            var apiCfg = new ConSysApiServiceConfig();
            apiCfg.endPoint = "/api";
            apiCfg.name = "Isolated Pool ConSys Test";
            apiCfg.autoStart = true;
            var service = (ConSysApiService) moduleRegistry.loadModule(apiCfg, 10_000L);

            ScheduledExecutorService readPool = service.getThreadPool();
            ExecutorService writePool = service.getWriteThreadPool();
            assertNotNull("Read thread pool must be initialized", readPool);
            assertNotNull("Write thread pool must be initialized", writePool);
            assertNotSame("Write pool must be isolated from read pool", readPool, writePool);
            assertFalse(readPool.isShutdown());
            assertFalse(writePool.isShutdown());

            service.stop();
            assertTrue("Read pool must be shut down in doStop()", readPool.isShutdown());
            assertTrue("Write pool must be shut down in doStop()", writePool.isShutdown());
            assertTrue("Read pool must terminate cleanly", readPool.isTerminated());
            assertTrue("Write pool must terminate cleanly", writePool.isTerminated());
        }
        finally
        {
            hub.stop();
        }
    }


    private static final class ExposedCommandHandler extends CommandHandler
    {
        ExposedCommandHandler(HandlerContext ctx, ScheduledExecutorService threadPool, ResourcePermissions permissions)
        {
            super(ctx, threadPool, permissions);
        }

        BigId invokeAddEntry(RequestContext ctx, ICommandData cmd) throws DataStoreException
        {
            return super.addEntry(ctx, cmd);
        }
    }


    private static final class DualPoolTestServlet extends RestApiServlet
    {
        DualPoolTestServlet(ScheduledExecutorService readPool, ExecutorService writePool)
        {
            super(
                new RestApiService() {
                    @Override
                    public String getPublicEndpointUrl()
                    {
                        return "http://localhost/sensorhub/api";
                    }

                    @Override
                    public ScheduledExecutorService getThreadPool()
                    {
                        return readPool;
                    }

                    @Override
                    public ExecutorService getWriteThreadPool()
                    {
                        return writePool;
                    }
                },
                (RestApiSecurity) Proxy.newProxyInstance(
                    RestApiSecurity.class.getClassLoader(),
                    new Class<?>[] { RestApiSecurity.class },
                    (proxy, method, args) -> null),
                null,
                LoggerFactory.getLogger(DualPoolTestServlet.class));
        }

        @Override
        protected RequestContext createContext(HttpServletRequest req, HttpServletResponse resp)
        {
            return new RequestContext(this, req, resp);
        }

        void invokeDispatch(HttpServletRequest req, HttpServletResponse resp, AsyncRequestAction action)
        {
            dispatchAsync(req, resp, action);
        }
    }


    private static final class MockAsyncHandle
    {
        final AtomicReference<AsyncListener> listenerRef = new AtomicReference<>();
        final AtomicInteger status = new AtomicInteger(HttpServletResponse.SC_OK);
        final AtomicInteger completeCalls = new AtomicInteger();
        final ByteArrayOutputStream body = new ByteArrayOutputStream();
        final AsyncContext asyncContext;
        final HttpServletRequest request;
        final HttpServletResponse response;

        MockAsyncHandle(String httpMethod, String uri)
        {
            this.response = (HttpServletResponse) Proxy.newProxyInstance(
                HttpServletResponse.class.getClassLoader(),
                new Class<?>[] { HttpServletResponse.class },
                (proxy, method, args) -> {
                    switch (method.getName())
                    {
                        case "setStatus":
                            status.set((Integer) args[0]);
                            return null;
                        case "isCommitted":
                            return false;
                        case "getOutputStream":
                            return new ServletOutputStream() {
                                @Override
                                public boolean isReady()
                                {
                                    return true;
                                }

                                @Override
                                public void setWriteListener(WriteListener writeListener)
                                {
                                }

                                @Override
                                public void write(int b)
                                {
                                    body.write(b);
                                }
                            };
                        default:
                            return defaultReturn(method.getReturnType());
                    }
                });

            AtomicReference<HttpServletRequest> reqHolder = new AtomicReference<>();
            this.asyncContext = (AsyncContext) Proxy.newProxyInstance(
                AsyncContext.class.getClassLoader(),
                new Class<?>[] { AsyncContext.class },
                (proxy, method, args) -> {
                    switch (method.getName())
                    {
                        case "addListener":
                            listenerRef.set((AsyncListener) args[0]);
                            return null;
                        case "complete":
                            completeCalls.incrementAndGet();
                            return null;
                        case "getTimeout":
                            return RestApiServlet.ASYNC_REQUEST_TIMEOUT_MS;
                        case "getRequest":
                            return reqHolder.get();
                        case "getResponse":
                            return response;
                        default:
                            return defaultReturn(method.getReturnType());
                    }
                });

            this.request = (HttpServletRequest) Proxy.newProxyInstance(
                HttpServletRequest.class.getClassLoader(),
                new Class<?>[] { HttpServletRequest.class },
                (proxy, method, args) -> {
                    switch (method.getName())
                    {
                        case "startAsync":
                            return asyncContext;
                        case "getAsyncContext":
                            return asyncContext;
                        case "getMethod":
                            return httpMethod;
                        case "getRequestURI":
                            return uri;
                        case "getPathInfo":
                            return uri.startsWith("/sensorhub/api") ? uri.substring("/sensorhub/api".length()) : uri;
                        case "getParameterMap":
                            return Collections.emptyMap();
                        case "getHeader":
                            return "Accept".equals(args[0]) ? "application/json" : null;
                        case "getRemoteAddr":
                            return "127.0.0.1";
                        default:
                            return defaultReturn(method.getReturnType());
                    }
                });
            reqHolder.set(this.request);
        }

        void fireTimeout() throws IOException
        {
            AsyncListener listener = listenerRef.get();
            if (listener != null)
                listener.onTimeout(new AsyncEvent(asyncContext, request, response));
        }

        private static Object defaultReturn(Class<?> returnType)
        {
            if (returnType == boolean.class)
                return false;
            if (returnType == int.class)
                return 0;
            if (returnType == long.class)
                return 0L;
            return null;
        }
    }
}
