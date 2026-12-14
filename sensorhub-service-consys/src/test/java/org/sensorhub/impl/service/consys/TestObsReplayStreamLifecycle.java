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

import static org.junit.Assert.*;
import java.io.ByteArrayOutputStream;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Instant;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.Test;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.data.IDataStreamInfo;
import org.sensorhub.api.data.IObsData;
import org.sensorhub.api.data.ObsData;
import org.sensorhub.api.datastore.obs.DataStreamKey;
import org.sensorhub.api.datastore.obs.IObsStore;
import org.sensorhub.api.datastore.obs.ObsFilter;
import org.sensorhub.impl.service.consys.obs.ObsHandler;
import org.sensorhub.impl.service.consys.obs.ObsStoreWrapper;
import org.sensorhub.impl.service.consys.resource.BaseResourceHandler;
import org.sensorhub.impl.service.consys.resource.RequestContext;
import org.sensorhub.impl.service.consys.resource.ResourceBinding;
import org.sensorhub.impl.service.consys.resource.ResourceLink;
import org.sensorhub.impl.service.consys.stream.StreamHandler;
import org.vast.data.DataBlockDouble;


public class TestObsReplayStreamLifecycle extends AbstractTestApiBase
{
    @Test
    public void testReplayClosesDataStoreStreamOnEmptyCompletionAndDisconnect() throws Exception
    {
        var systemTests = new TestSystems();
        var dsTests = new TestDataStreams();
        var obsTests = new TestObservations();
        systemTests.apiRootUrl = apiRootUrl;
        dsTests.apiRootUrl = apiRootUrl;
        obsTests.apiRootUrl = apiRootUrl;

        var sysUrl = systemTests.addFeature(20);
        var dsUrl = dsTests.addDatastreamOmJson(sysUrl, 1);
        var t0 = Instant.now().minusSeconds(60);
        obsTests.addObservation(dsUrl, t0, 1);
        var dsId = hub.getIdEncoders().getDataStreamIdEncoder().decodeID(getResourceId(dsUrl));
        IDataStreamInfo dsInfo = hub.getDatabaseRegistry().getFederatedDatabase().getDataStreamStore().get(new DataStreamKey(dsId));
        assertNotNull(dsInfo);

        var rootHandler = (RootHandler)service.getServlet().getRootHandler();
        var obsHandler = (ObsHandler)rootHandler.subResources.get(OBS_COLLECTION);
        Field dataStoreField = BaseResourceHandler.class.getDeclaredField("dataStore");
        dataStoreField.setAccessible(true);
        IObsStore origStore = (IObsStore)dataStoreField.get(obsHandler);

        Method startReplay = ObsHandler.class.getDeclaredMethod(
            "startReplayStream",
            RequestContext.class,
            BigId.class,
            ObsFilter.class,
            double.class,
            ResourceBinding.class);
        startReplay.setAccessible(true);

        var closeCount = new AtomicInteger();
        var emptyClosed = new CountDownLatch(1);
        var completionClosed = new CountDownLatch(1);
        var disconnectClosed = new CountDownLatch(1);

        try
        {
            // 1. Empty stream closes immediately
            dataStoreField.set(obsHandler, new TrackingObsStore(origStore, List.of(), closeCount, emptyClosed));
            var emptyStream = new StubStreamHandler();
            var emptyCtx = newStreamingContext(emptyStream, dsInfo);
            startReplay.invoke(obsHandler, emptyCtx, dsId, new ObsFilter.Builder().build(), 1.0, new NoopBinding(emptyCtx));
            assertTrue("Empty replay must close underlying datastore stream", emptyClosed.await(2, TimeUnit.SECONDS));
            assertEquals(1, closeCount.get());
            assertTrue(emptyStream.closed);

            // 2. Normal completion to EOF closes underlying datastore stream
            var obs1 = new ObsData.Builder()
                .withDataStream(dsId)
                .withPhenomenonTime(t0)
                .withResult(new DataBlockDouble(1))
                .build();
            dataStoreField.set(obsHandler, new TrackingObsStore(
                origStore, List.of(Map.entry(BigId.fromLong(1, 1L), obs1)), closeCount, completionClosed));
            var doneStream = new StubStreamHandler();
            var doneCtx = newStreamingContext(doneStream, dsInfo);
            startReplay.invoke(obsHandler, doneCtx, dsId, new ObsFilter.Builder().build(), 1000.0, new NoopBinding(doneCtx));
            assertTrue("Completed replay must close underlying datastore stream", completionClosed.await(5, TimeUnit.SECONDS));
            assertEquals(2, closeCount.get());

            // 3. Client disconnect closes underlying datastore stream while future item is pending
            var obsFuture = new ObsData.Builder()
                .withDataStream(dsId)
                .withPhenomenonTime(t0.plusSeconds(300))
                .withResult(new DataBlockDouble(1))
                .build();
            dataStoreField.set(obsHandler, new TrackingObsStore(
                origStore,
                List.of(Map.entry(BigId.fromLong(1, 2L), obs1), Map.entry(BigId.fromLong(1, 3L), obsFuture)),
                closeCount,
                disconnectClosed));
            var discStream = new StubStreamHandler();
            var discCtx = newStreamingContext(discStream, dsInfo);
            startReplay.invoke(obsHandler, discCtx, dsId, new ObsFilter.Builder().build(), 1.0, new NoopBinding(discCtx));
            Thread.sleep(50);
            discStream.triggerClientClose();
            assertTrue("Disconnected replay must close underlying datastore stream", disconnectClosed.await(5, TimeUnit.SECONDS));
            assertEquals(3, closeCount.get());
        }
        finally
        {
            dataStoreField.set(obsHandler, origStore);
        }
    }


    private RequestContext newStreamingContext(StreamHandler streamHandler, IDataStreamInfo dsInfo)
    {
        HttpServletRequest req = (HttpServletRequest)Proxy.newProxyInstance(
            HttpServletRequest.class.getClassLoader(),
            new Class<?>[] { HttpServletRequest.class },
            (proxy, method, args) -> switch (method.getName()) {
                case "getPathInfo" -> "/observations";
                case "getParameterMap" -> Collections.emptyMap();
                case "getContentType" -> "application/json";
                default -> null;
            });
        HttpServletResponse resp = (HttpServletResponse)Proxy.newProxyInstance(
            HttpServletResponse.class.getClassLoader(),
            new Class<?>[] { HttpServletResponse.class },
            (proxy, method, args) -> null);
        var ctx = new RequestContext(service.getServlet(), req, resp, streamHandler);
        var ctxData = new org.sensorhub.impl.service.consys.obs.ObsHandler.ObsHandlerContextData();
        ctxData.dsInfo = dsInfo;
        ctx.setData(ctxData);
        return ctx;
    }


    private static class TrackingObsStore extends ObsStoreWrapper
    {
        final List<Map.Entry<BigId, IObsData>> entries;
        final AtomicInteger closeCount;
        final CountDownLatch latch;

        TrackingObsStore(IObsStore base, List<Map.Entry<BigId, IObsData>> entries, AtomicInteger closeCount, CountDownLatch latch)
        {
            super(base, base);
            this.entries = entries;
            this.closeCount = closeCount;
            this.latch = latch;
        }

        @Override
        public Stream<Map.Entry<BigId, IObsData>> selectEntries(ObsFilter query)
        {
            return selectEntries(query, Collections.emptySet());
        }

        @Override
        public Stream<Map.Entry<BigId, IObsData>> selectEntries(ObsFilter query, Set<ObsField> fields)
        {
            return entries.stream().onClose(() -> {
                closeCount.incrementAndGet();
                latch.countDown();
            });
        }
    }


    private static class StubStreamHandler implements StreamHandler
    {
        volatile Runnable closeCallback;
        volatile boolean closed;
        final OutputStream out = new ByteArrayOutputStream();

        @Override
        public void setStartCallback(Runnable onStart) {}

        @Override
        public void setCloseCallback(Runnable onClose)
        {
            this.closeCallback = onClose;
        }

        @Override
        public OutputStream getOutputStream()
        {
            return out;
        }

        @Override
        public void sendPacket() {}

        @Override
        public void close()
        {
            this.closed = true;
        }

        void triggerClientClose()
        {
            Runnable cb = this.closeCallback;
            if (cb != null)
                cb.run();
        }
    }


    private static class NoopBinding extends ResourceBinding<BigId, IObsData>
    {
        NoopBinding(RequestContext ctx)
        {
            super(ctx, null);
        }

        @Override
        public IObsData deserialize() { return null; }

        @Override
        public void serialize(BigId key, IObsData res, boolean showLinks) {}

        @Override
        public void startCollection() {}

        @Override
        public void endCollection(Collection<ResourceLink> links) {}
    }
}
