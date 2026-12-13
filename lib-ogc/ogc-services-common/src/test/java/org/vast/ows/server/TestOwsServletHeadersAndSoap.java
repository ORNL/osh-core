/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.vast.ows.server;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import org.junit.Test;
import org.vast.ows.OWSException;
import org.vast.ows.OWSRequest;
import org.vast.ows.OWSUtils;
import org.vast.xml.DOMHelper;
import org.w3c.dom.Element;


public class TestOwsServletHeadersAndSoap
{
    private static final class StubOwsServlet extends OWSServlet
    {
        private static final long serialVersionUID = 1L;

        @Override
        protected void handleRequest(OWSRequest request) throws IOException, OWSException
        {
        }

        @Override
        protected String getServiceType()
        {
            return "TEST";
        }
    }


    @Test
    public void testSoapEnvelopeValidationAndBodyLookup() throws Exception
    {
        StubOwsServlet servlet = new StubOwsServlet();

        String validSoap =
            "<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
            "  <soap:Body><GetCapabilities xmlns=\"http://example.org/test\"/></soap:Body>" +
            "</soap:Envelope>";
        DOMHelper validDom = new DOMHelper(new ByteArrayInputStream(validSoap.getBytes(StandardCharsets.UTF_8)), false);
        assertEquals(OWSUtils.SOAP12_URI, servlet.getSoapVersion(validDom));
        Element payload = servlet.getSoapBody(validDom);
        assertEquals("GetCapabilities", payload.getLocalName());

        // Non-Envelope root element in SOAP namespace must not be accepted as SOAP Envelope
        String wrongRoot =
            "<soap:NotEnvelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
            "  <soap:Body><GetCapabilities/></soap:Body>" +
            "</soap:NotEnvelope>";
        DOMHelper wrongRootDom = new DOMHelper(new ByteArrayInputStream(wrongRoot.getBytes(StandardCharsets.UTF_8)), false);
        assertNull(servlet.getSoapVersion(wrongRootDom));

        // Body element in mismatched namespace must be rejected
        String wrongBodyNs =
            "<soap:Envelope xmlns:soap=\"http://www.w3.org/2003/05/soap-envelope\">" +
            "  <Body xmlns=\"http://example.org/other\"><GetCapabilities/></Body>" +
            "</soap:Envelope>";
        DOMHelper wrongBodyDom = new DOMHelper(new ByteArrayInputStream(wrongBodyNs.getBytes(StandardCharsets.UTF_8)), false);
        try
        {
            servlet.getSoapBody(wrongBodyDom);
            fail("Expected IOException for SOAP Body in non-matching namespace");
        }
        catch (IOException expected)
        {
            assertTrue(expected.getMessage().contains("Body"));
        }
    }


    @Test
    public void testLogSanitizationAndSensitiveQueryRedaction()
    {
        assertEquals("GET_line2_tab", OWSServlet.sanitizeForLog("GET\rline2\ntab"));
        String redacted = OWSServlet.redactSensitiveQueryParams(
            "service=SOS&token=abc123&request=GetObs&api_key=xyz&password=secret");
        assertTrue(redacted.contains("service=SOS"));
        assertTrue(redacted.contains("request=GetObs"));
        assertFalse(redacted.contains("abc123"));
        assertFalse(redacted.contains("xyz"));
        assertFalse(redacted.contains("secret"));
    }


    @Test
    public void testOwsUtilsClientDisconnectDetection()
    {
        assertTrue(OWSUtils.isClientDisconnectError(new EOFException("Client closed stream")));
        assertTrue(OWSUtils.isClientDisconnectError(new IOException("Wrapped", new EOFException("Broken pipe"))));
        assertFalse(OWSUtils.isClientDisconnectError(new IOException("Unexpected serialization failure")));
    }
}
