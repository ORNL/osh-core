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
import static org.junit.Assert.assertTrue;
import java.io.IOException;
import java.lang.reflect.Proxy;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Instant;
import java.util.Collections;
import java.util.concurrent.atomic.AtomicReference;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.junit.Before;
import org.junit.Test;
import org.sensorhub.api.common.SensorHubException;
import org.sensorhub.impl.service.consys.resource.RequestContext;
import org.sensorhub.impl.service.consys.resource.ResourceFormat;
import org.vast.util.TimeExtent;
import com.google.gson.JsonObject;


public class TestConSysContentTypeNegotiation extends AbstractTestApiBase
{
    TestSystems systemTests;
    TestDataStreams dataStreamTests;
    TestControlStreams controlStreamTests;
    TestObservations obsTests;


    @Before
    public void setup() throws IOException, SensorHubException
    {
        super.setup();
        systemTests = new TestSystems();
        systemTests.apiRootUrl = apiRootUrl;
        dataStreamTests = new TestDataStreams();
        dataStreamTests.apiRootUrl = apiRootUrl;
        controlStreamTests = new TestControlStreams();
        controlStreamTests.apiRootUrl = apiRootUrl;
        obsTests = new TestObservations();
        obsTests.apiRootUrl = apiRootUrl;
    }


    @Test
    public void testSingleResourceAutoEmitsJsonContentType() throws Exception
    {
        var sysUrl = addSystemWithValidTime(1, "2025-01-01T00:00:00Z/now");
        var dsUrl = dataStreamTests.addDatastreamOmJson(sysUrl, 1);
        var csUrl = controlStreamTests.addControlJson(sysUrl, 1);
        obsTests.addObservation(dsUrl, Instant.parse("2025-06-01T00:00:00Z"), 1);

        // /datastreams/{id}/schema?obsFormat=application/swe+json (both JSON and wildcard Accept)
        assertMediaType(
            sendGetRequestWithAccept(concat(dsUrl, "schema?obsFormat=application/swe%2Bjson"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(dsUrl, "schema?obsFormat=application/swe%2Bjson"), "*/*"),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(dsUrl, "schema"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());

        // /datastreams/{id}, /datastreams/{id}/stats, /datastreams/{id}?f=auto
        assertMediaType(
            sendGetRequestWithAccept(dsUrl, ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(dsUrl, "stats"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(dsUrl + "?f=auto", ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());

        // /controlstreams/{id} and /controlstreams/{id}/schema?commandFormat=application/swe+json
        assertMediaType(
            sendGetRequestWithAccept(csUrl, ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(csUrl, "schema?commandFormat=application/swe%2Bjson"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());

        // /conformance
        assertMediaType(
            sendGetRequestWithAccept("conformance", ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept("conformance", "*/*"),
            ResourceFormat.JSON.getMimeType());

        // /systems/{id} and /systems/{id}/history/{validTime}
        assertMediaType(
            sendGetRequestWithAccept(sysUrl, ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(sysUrl, "history/2025-06-01T00:00:00Z"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.JSON.getMimeType());
    }


    @Test
    public void testBrowserHtmlAutoEmitsHtmlContentType() throws Exception
    {
        var sysUrl = addSystemWithValidTime(1, "2025-01-01T00:00:00Z/now");
        var dsUrl = dataStreamTests.addDatastreamOmJson(sysUrl, 1);
        var csUrl = controlStreamTests.addControlJson(sysUrl, 1);
        var browserAccept = "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8";

        assertMediaType(
            sendGetRequestWithAccept(dsUrl, browserAccept),
            ResourceFormat.HTML.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(dsUrl, "schema?obsFormat=application/swe%2Bjson"), browserAccept),
            ResourceFormat.HTML.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(csUrl, "schema?commandFormat=application/swe%2Bjson"), browserAccept),
            ResourceFormat.HTML.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept("conformance", browserAccept),
            ResourceFormat.HTML.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(sysUrl, browserAccept),
            ResourceFormat.HTML.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(sysUrl, "history/2025-06-01T00:00:00Z"), browserAccept),
            ResourceFormat.HTML.getMimeType());
    }


    @Test
    public void testExplicitFormatParamPreservedUnchanged() throws Exception
    {
        var sysUrl = addSystemWithValidTime(1, "2025-01-01T00:00:00Z/now");
        var dsUrl = dataStreamTests.addDatastreamOmJson(sysUrl, 1);

        // Single resource explicit GeoJSON, SensorML JSON, SensorML XML, HTML
        assertMediaType(
            sendGetRequestWithAccept(sysUrl + "?f=application/geo%2Bjson", ResourceFormat.JSON.getMimeType()),
            ResourceFormat.GEOJSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(sysUrl + "?f=application/sml%2Bjson", ResourceFormat.JSON.getMimeType()),
            ResourceFormat.SML_JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(sysUrl + "?f=application/sml%2Bxml", ResourceFormat.APPLI_XML.getMimeType()),
            ResourceFormat.APPLI_XML.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(dsUrl + "?f=text/html", ResourceFormat.JSON.getMimeType()),
            ResourceFormat.HTML.getMimeType());

        // History explicit GeoJSON and SensorML JSON
        assertMediaType(
            sendGetRequestWithAccept(concat(sysUrl, "history/2025-06-01T00:00:00Z?f=application/geo%2Bjson"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.GEOJSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(sysUrl, "history/2025-06-01T00:00:00Z?f=application/sml%2Bjson"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.SML_JSON.getMimeType());

        // Collection explicit GeoJSON, SensorML JSON, and OM JSON
        var geoJsonCollection = sendGetRequestWithAccept(SYSTEM_COLLECTION + "?f=application/geo%2Bjson", ResourceFormat.JSON.getMimeType());
        assertMediaType(geoJsonCollection, ResourceFormat.GEOJSON.getMimeType());
        var geoJsonBody = (JsonObject)parseJsonResponse(geoJsonCollection);
        assertEquals("FeatureCollection", geoJsonBody.get("type").getAsString());

        assertMediaType(
            sendGetRequestWithAccept(SYSTEM_COLLECTION + "?f=application/sml%2Bjson", ResourceFormat.JSON.getMimeType()),
            ResourceFormat.SML_JSON.getMimeType());
        assertMediaType(
            sendGetRequestWithAccept(concat(dsUrl, OBS_COLLECTION + "?f=application/om%2Bjson"), ResourceFormat.JSON.getMimeType()),
            ResourceFormat.OM_JSON.getMimeType());
    }


    @Test
    public void testPagingLinksDoNotEmitAutoMimeType() throws Exception
    {
        systemTests.addFeature(1, false);
        systemTests.addFeature(2, false);

        var resp = sendGetRequestWithAccept(SYSTEM_COLLECTION + "?limit=1", ResourceFormat.JSON.getMimeType());
        assertMediaType(resp, ResourceFormat.JSON.getMimeType());

        var json = (JsonObject)parseJsonResponse(resp);
        var links = json.getAsJsonArray("links");
        assertNotNull(links);
        assertTrue(links.size() >= 1);
        for (var linkEl : links)
        {
            var type = linkEl.getAsJsonObject().get("type").getAsString();
            assertFalse("Paging link must not advertise 'auto' MIME type", ResourceFormat.AUTO.getMimeType().equalsIgnoreCase(type));
            assertEquals(ResourceFormat.JSON.getMimeType(), type);
        }
    }


    @Test
    public void testRequestContextRefusesAutoContentType()
    {
        var lastContentType = new AtomicReference<String>();
        var req = (HttpServletRequest)Proxy.newProxyInstance(
            HttpServletRequest.class.getClassLoader(),
            new Class<?>[] { HttpServletRequest.class },
            (proxy, method, args) -> {
                switch (method.getName())
                {
                    case "getPathInfo":
                        return "/datastreams/abc/schema";
                    case "getParameterMap":
                        return Collections.emptyMap();
                    case "getContentType":
                        return null;
                    default:
                        return null;
                }
            });
        var resp = (HttpServletResponse)Proxy.newProxyInstance(
            HttpServletResponse.class.getClassLoader(),
            new Class<?>[] { HttpServletResponse.class },
            (proxy, method, args) -> {
                if ("setContentType".equals(method.getName()))
                    lastContentType.set((String)args[0]);
                return null;
            });

        var ctx = new RequestContext(service.getServlet(), req, resp);
        ctx.setResponseFormat(ResourceFormat.JSON);
        assertEquals(ResourceFormat.JSON.getMimeType(), lastContentType.get());

        // Setting AUTO format or literal "auto" MIME type must never overwrite a valid Content-Type
        ctx.setResponseFormat(ResourceFormat.AUTO);
        assertEquals(ResourceFormat.AUTO, ctx.getFormat());
        assertEquals(ResourceFormat.JSON.getMimeType(), lastContentType.get());

        ctx.setResponseContentType(ResourceFormat.AUTO.getMimeType());
        ctx.setResponseContentType("AUTO");
        assertEquals(ResourceFormat.JSON.getMimeType(), lastContentType.get());
    }


    private String addSystemWithValidTime(int num, String validTimeStr) throws Exception
    {
        var json = systemTests.createFeatureGeoJson(num, TimeExtent.parse(validTimeStr), Collections.emptyMap());
        var resp = sendPostRequest(SYSTEM_COLLECTION, json);
        return getLocation(resp);
    }


    private void assertMediaType(HttpResponse<String> resp, String expectedMimeType)
    {
        checkStatusCode(resp, 200);
        var contentType = resp.headers().firstValue("Content-Type").orElse("");
        assertFalse("Response Content-Type must never be literal 'auto': " + contentType,
            contentType.trim().toLowerCase().startsWith(ResourceFormat.AUTO.getMimeType()));
        var mediaType = contentType.split(";")[0].trim().toLowerCase();
        assertEquals("Unexpected Content-Type header: " + contentType,
            expectedMimeType.toLowerCase(), mediaType);
    }


    private HttpResponse<String> sendGetRequestWithAccept(String path, String accept) throws IOException
    {
        try
        {
            HttpClient client = HttpClient.newHttpClient();
            HttpRequest.Builder reqBuilder = HttpRequest.newBuilder()
                .GET()
                .uri(URI.create(concat(apiRootUrl, path)));
            if (accept != null)
                reqBuilder.header("Accept", accept);

            return client.send(reqBuilder.build(), HttpResponse.BodyHandlers.ofString());
        }
        catch (InterruptedException e)
        {
            throw new IOException(e);
        }
    }
}
