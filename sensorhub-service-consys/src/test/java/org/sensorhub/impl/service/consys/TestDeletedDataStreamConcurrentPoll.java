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
import java.io.IOException;
import java.lang.reflect.Field;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.Before;
import org.junit.Test;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.common.SensorHubException;
import org.sensorhub.api.data.IDataStreamInfo;
import org.sensorhub.api.datastore.obs.DataStreamKey;
import org.sensorhub.api.datastore.obs.IDataStreamStore;
import org.sensorhub.api.datastore.obs.IObsStore;
import org.sensorhub.impl.service.consys.obs.DataStreamHandler;
import org.sensorhub.impl.service.consys.obs.DataStreamStoreWrapper;
import org.sensorhub.impl.service.consys.obs.ObsHandler;
import org.sensorhub.impl.service.consys.obs.ObsStoreWrapper;
import org.sensorhub.impl.service.consys.resource.BaseResourceHandler;
import org.sensorhub.impl.service.consys.resource.ResourceFormat;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;


/**
 * Regression tests for ORNL/oscar#261: concurrent deleted-datastream polls must
 * return clean HTTP 404 (single-datastream or single-observation) or gracefully
 * skip vanished datastreams in multi-datastream batches instead of throwing
 * HTTP 500 NullPointerException.
 */
public class TestDeletedDataStreamConcurrentPoll extends AbstractTestApiBase
{
    TestSystems systemTests = new TestSystems();
    TestDataStreams dataStreamTests = new TestDataStreams();
    TestObservations obsTests = new TestObservations();


    @Before
    public void setup() throws IOException, SensorHubException
    {
        super.setup();
        systemTests.apiRootUrl = apiRootUrl;
        dataStreamTests.apiRootUrl = apiRootUrl;
        obsTests.apiRootUrl = apiRootUrl;
    }


    @Test
    public void testSingleDataStreamLatestPollReturns404WhenDeletedBeforeBinding() throws Exception
    {
        var sysUrl = systemTests.addFeature(10);
        var dsUrl = dataStreamTests.addDatastreamOmJson(sysUrl, 1);
        obsTests.addObservation(dsUrl, Instant.now(), 1);

        var dsIdStr = getResourceId(dsUrl);
        var dsInternalId = hub.getIdEncoders().getDataStreamIdEncoder().decodeID(dsIdStr);

        // Delete the datastream from the real store while making DataStreamHandler.isValidID
        // still report it present (simulating deletion in the TOCTOU window between
        // DataStreamHandler.isValidID and ObsHandler.getBinding).
        var rootHandler = (RootHandler)service.getServlet().getRootHandler();
        var dsHandler = (DataStreamHandler)rootHandler.subResources.get(DATASTREAM_COLLECTION);
        Field dataStoreField = BaseResourceHandler.class.getDeclaredField("dataStore");
        dataStoreField.setAccessible(true);
        IDataStreamStore origDsStore = (IDataStreamStore)dataStoreField.get(dsHandler);
        dataStoreField.set(dsHandler, new StaleContainsDataStreamStore(origDsStore, Set.of(dsInternalId)));

        sendDeleteRequestAndCheckStatus(dsUrl, 204);

        // Default AUTO format, explicit OM+JSON, and SWE+JSON must all return 404 (never 500 NPE)
        for (String query : List.of(
            "?resultTime=latest",
            "?resultTime=latest&f=application/om%2Bjson",
            "?resultTime=latest&f=application/swe%2Bjson"))
        {
            var resp = sendGetRequest(concat(dsUrl, OBS_COLLECTION) + query);
            assertEquals("Expected clean 404 for " + query + " body=" + resp.body(), 404, resp.statusCode());
            var contentType = resp.headers().firstValue("Content-Type").orElse("");
            assertTrue("Expected JSON error Content-Type, got: " + contentType,
                contentType.toLowerCase().startsWith(ResourceFormat.JSON.getMimeType()));
            var errJson = JsonParser.parseString(resp.body()).getAsJsonObject();
            assertEquals(404, errJson.get("status").getAsInt());
        }

        // POST into the vanished datastream in the same TOCTOU window must also return 404 (never 500 NPE)
        var postResp = sendPostRequest(
            concat(dsUrl, OBS_COLLECTION),
            obsTests.createObservationNoFoi(Instant.now(), 1000L, 2));
        assertEquals("Expected clean 404 on POST to vanished datastream, body=" + postResp.body(),
            404, postResp.statusCode());
    }


    @Test
    public void testMultiDataStreamLatestPollSkipsVanishedDataStreamWithoutNpe() throws Exception
    {
        var sysUrl = systemTests.addFeature(11);
        var dsUrl1 = dataStreamTests.addDatastreamOmJson(sysUrl, 1);
        var dsUrl2 = dataStreamTests.addDatastreamOmJson(sysUrl, 2);

        var t0 = Instant.parse("2026-01-01T00:00:00Z");
        obsTests.addObservation(dsUrl1, t0, 10);
        obsTests.addObservation(dsUrl2, t0.plusSeconds(5), 20);

        var dsId1Str = getResourceId(dsUrl1);
        var dsId2Str = getResourceId(dsUrl2);
        var dsId1 = hub.getIdEncoders().getDataStreamIdEncoder().decodeID(dsId1Str);

        // Simulate ds1 disappearing from dataStreamStore AFTER observations for both ds1 & ds2
        // were returned by selectEntries (before ObsBindingOmJson resolves ds1's schema writer).
        var rootHandler = (RootHandler)service.getServlet().getRootHandler();
        var obsHandler = (ObsHandler)rootHandler.subResources.get(OBS_COLLECTION);
        Field dataStoreField = BaseResourceHandler.class.getDeclaredField("dataStore");
        dataStoreField.setAccessible(true);
        IObsStore origObsStore = (IObsStore)dataStoreField.get(obsHandler);
        dataStoreField.set(obsHandler, new VanishingDataStreamObsStore(origObsStore, Set.of(dsId1)));

        // Multi-datastream poll: must skip ds1 cleanly and serialize ds2 with HTTP 200
        var multiResp = sendGetRequest(
            OBS_COLLECTION + "?resultTime=latest&dataStream=" + dsId1Str + "," + dsId2Str);
        checkStatusCode(multiResp, 200);
        var multiJson = (JsonObject)parseJsonResponse(multiResp);
        var items = multiJson.getAsJsonArray("items");
        assertNotNull(items);
        assertEquals("Vanished datastream entry should be skipped while surviving datastream is returned",
            1, items.size());
        assertEquals(dsId2Str, items.get(0).getAsJsonObject().get("datastream@id").getAsString());

        // Single-target batch poll on /observations?dataStream=<vanished>: empty items array, HTTP 200
        var singleBatchResp = sendGetRequest(
            OBS_COLLECTION + "?resultTime=latest&dataStream=" + dsId1Str);
        checkStatusCode(singleBatchResp, 200);
        var singleBatchJson = (JsonObject)parseJsonResponse(singleBatchResp);
        assertEquals(0, singleBatchJson.getAsJsonArray("items").size());
    }


    @Test
    public void testSingleObservationByIdReturns404WhenDataStreamVanishesBeforeSerialization() throws Exception
    {
        var sysUrl = systemTests.addFeature(12);
        var dsUrl = dataStreamTests.addDatastreamOmJson(sysUrl, 1);
        var obsUrl = obsTests.addObservation(dsUrl, Instant.now(), 42);

        var dsId = hub.getIdEncoders().getDataStreamIdEncoder().decodeID(getResourceId(dsUrl));

        var rootHandler = (RootHandler)service.getServlet().getRootHandler();
        var obsHandler = (ObsHandler)rootHandler.subResources.get(OBS_COLLECTION);
        Field dataStoreField = BaseResourceHandler.class.getDeclaredField("dataStore");
        dataStoreField.setAccessible(true);
        IObsStore origObsStore = (IObsStore)dataStoreField.get(obsHandler);
        dataStoreField.set(obsHandler, new VanishingDataStreamObsStore(origObsStore, Set.of(dsId)));

        var resp = sendGetRequest(obsUrl);
        assertEquals("Expected clean 404 when observation's datastream vanished before serialization, body=" + resp.body(),
            404, resp.statusCode());
        var errJson = JsonParser.parseString(resp.body()).getAsJsonObject();
        assertEquals(404, errJson.get("status").getAsInt());
    }


    @Test
    public void testTopLevelObservationsSweFormatReturns400NotNpe() throws Exception
    {
        var resp = sendGetRequest(OBS_COLLECTION + "?resultTime=latest&f=application/swe%2Bjson");
        assertEquals("SWE Common on top-level /observations without datastream schema must return 400, not 500",
            400, resp.statusCode());
    }


    @Test
    public void testConcurrentDeleteDuringRepeatedLatestPollsNeverReturns500() throws Exception
    {
        var sysUrl = systemTests.addFeature(13);
        int numStreams = 8;
        var dsUrls = new ArrayList<String>();
        var dsIds = new ArrayList<String>();
        var baseTime = Instant.parse("2026-02-01T00:00:00Z");

        for (int i = 0; i < numStreams; i++)
        {
            var dsUrl = dataStreamTests.addDatastreamOmJson(sysUrl, i + 1);
            obsTests.addObservation(dsUrl, baseTime.plusSeconds(i), i + 1);
            dsUrls.add(dsUrl);
            dsIds.add(getResourceId(dsUrl));
        }

        var allIdsCsv = String.join(",", dsIds);
        var stopFlag = new AtomicBoolean(false);
        var failures = new CopyOnWriteArrayList<String>();
        var started = new CountDownLatch(2);
        var pool = Executors.newFixedThreadPool(2);
        var client = HttpClient.newHttpClient();

        try
        {
            // Poller 1: single-datastream /datastreams/{id}/observations?resultTime=latest
            pool.submit(() -> {
                started.countDown();
                int idx = 0;
                while (!stopFlag.get())
                {
                    var url = concat(apiRootUrl, concat(dsUrls.get(idx % numStreams), OBS_COLLECTION) + "?resultTime=latest");
                    idx++;
                    pollAndValidate(client, url, failures);
                }
            });

            // Poller 2: multi-datastream /observations?resultTime=latest&dataStream=...
            pool.submit(() -> {
                started.countDown();
                var url = concat(apiRootUrl, OBS_COLLECTION + "?resultTime=latest&dataStream=" + allIdsCsv);
                while (!stopFlag.get())
                {
                    pollAndValidate(client, url, failures);
                }
            });

            assertTrue(started.await(5, TimeUnit.SECONDS));

            // Concurrently delete datastreams one by one while pollers hammer both endpoints
            for (var dsUrl : dsUrls)
            {
                Thread.sleep(15);
                sendDeleteRequestAndCheckStatus(dsUrl, 204);
            }
            Thread.sleep(50);
        }
        finally
        {
            stopFlag.set(true);
            pool.shutdown();
            assertTrue(pool.awaitTermination(10, TimeUnit.SECONDS));
        }

        assertTrue("Unexpected HTTP 500 or malformed JSON during concurrent delete: " + failures,
            failures.isEmpty());
    }


    private static void pollAndValidate(HttpClient client, String url, List<String> failures)
    {
        try
        {
            var req = HttpRequest.newBuilder()
                .GET()
                .uri(URI.create(url))
                .header("Accept", ResourceFormat.JSON.getMimeType())
                .build();
            HttpResponse<String> resp = client.send(req, HttpResponse.BodyHandlers.ofString());
            int status = resp.statusCode();
            if (status != 200 && status != 404)
            {
                failures.add("HTTP " + status + " for " + url + ": " + resp.body());
                return;
            }
            var parsed = JsonParser.parseString(resp.body()).getAsJsonObject();
            if (status == 200 && !parsed.has("items"))
                failures.add("Missing items array for " + url + ": " + resp.body());
        }
        catch (Exception e)
        {
            failures.add("Exception polling " + url + ": " + e);
        }
    }


    /**
     * Wraps a datastream store so containsKey reports selected IDs as still existing
     * after deletion, deterministically opening the TOCTOU window between
     * DataStreamHandler.isValidID and ObsHandler.getBinding.
     */
    private static class StaleContainsDataStreamStore extends DataStreamStoreWrapper
    {
        private final Set<BigId> staleIds;

        StaleContainsDataStreamStore(IDataStreamStore delegate, Set<BigId> staleIds)
        {
            super(delegate, delegate);
            this.staleIds = staleIds;
        }

        @Override
        public boolean containsKey(Object key)
        {
            if (key instanceof DataStreamKey && staleIds.contains(((DataStreamKey)key).getInternalID()))
                return true;
            return super.containsKey(key);
        }
    }


    /**
     * Wraps an obs store whose getDataStreams().get(...) returns null for selected
     * datastream IDs while observation rows are still returned by selectEntries/get,
     * deterministically reproducing a mid-flight datastream deletion before serialization.
     */
    private static class VanishingDataStreamObsStore extends ObsStoreWrapper
    {
        private final IDataStreamStore hidingDataStreamStore;

        VanishingDataStreamObsStore(IObsStore delegate, Set<BigId> vanishedDsIds)
        {
            super(delegate, delegate);
            this.hidingDataStreamStore = new DataStreamStoreWrapper(delegate.getDataStreams(), delegate.getDataStreams()) {
                @Override
                public IDataStreamInfo get(Object key)
                {
                    if (key instanceof DataStreamKey && vanishedDsIds.contains(((DataStreamKey)key).getInternalID()))
                        return null;
                    return super.get(key);
                }
            };
        }

        @Override
        public IDataStreamStore getDataStreams()
        {
            return hidingDataStreamStore;
        }
    }
}
