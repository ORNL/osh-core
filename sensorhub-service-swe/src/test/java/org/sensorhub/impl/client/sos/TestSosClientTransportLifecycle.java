/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.client.sos;

import static org.junit.Assert.*;
import java.io.IOException;
import java.net.Authenticator;
import java.net.PasswordAuthentication;
import java.util.concurrent.atomic.AtomicReference;
import net.opengis.swe.v20.DataBlock;
import org.junit.Test;
import org.vast.ows.sos.GetResultRequest;


public class TestSosClientTransportLifecycle
{
    @Test
    public void testRefusesBasicAuthOverCleartextWebSocket()
    {
        Authenticator.setDefault(new Authenticator()
        {
            @Override
            protected PasswordAuthentication getPasswordAuthentication()
            {
                return new PasswordAuthentication("operator", "test-pass".toCharArray());
            }
        });
        try
        {
            GetResultRequest req = new GetResultRequest();
            req.setVersion("2.0");
            req.setGetServer("http://sos.example.org/sensorhub/sos");
            req.setOffering("urn:example:offering:1");
            req.getObservables().add("urn:example:obs:1");

            SOSClient client = new SOSClient(req, true, 1000L, 0, 100L);
            AtomicReference<SOSClient.StreamingStopReason> stopReason = new AtomicReference<>();
            AtomicReference<Throwable> stopCause = new AtomicReference<>();

            client.streamingStarted = true;
            client.connectWithWebSockets(null, new SOSClient.StreamingListener()
            {
                @Override
                public void recordReceived(DataBlock data)
                {
                }

                @Override
                public void stopped(SOSClient.StreamingStopReason reason, Throwable cause)
                {
                    stopReason.set(reason);
                    stopCause.set(cause);
                }
            });

            assertFalse(client.isStreamingStarted());
            assertEquals(SOSClient.StreamingStopReason.EXCEPTION, stopReason.get());
            assertTrue("Unexpected cause: " + stopCause.get(), stopCause.get() instanceof IOException);
            assertTrue("Unexpected message: " + stopCause.get().getMessage(),
                stopCause.get().getMessage().contains("non-TLS WebSocket"));
        }
        finally
        {
            Authenticator.setDefault(null);
        }
    }


    @Test
    public void testStopStreamResetsStreamingFlagAndHandlesNullHandles()
    {
        GetResultRequest req = new GetResultRequest();
        req.setGetServer("https://sos.example.org/sensorhub/sos");
        SOSClient client = new SOSClient(req, false, 1000L, 0, 100L);

        client.streamingStarted = true;
        client.stopStream();
        assertFalse(client.isStreamingStarted());
        assertNull(client.activeHttpConnection);
        assertNull(client.activeHttpStream);
    }
}
