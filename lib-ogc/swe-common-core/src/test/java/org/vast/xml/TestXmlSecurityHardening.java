/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.vast.xml;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import net.opengis.HrefResolverXML;
import net.opengis.OgcPropertyImpl;
import net.opengis.swe.v20.DataBlock;
import net.opengis.swe.v20.DataRecord;
import org.junit.Test;
import org.vast.swe.SWEHelper;
import org.vast.swe.fast.XmlDataParser;
import org.vast.util.ResolveException;


public class TestXmlSecurityHardening
{
    private static final String XXE_FILE_PAYLOAD =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>\n" +
        "<root>&xxe;</root>";

    private static final String XXE_EXTERNAL_DTD_PAYLOAD =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<!DOCTYPE foo SYSTEM \"http://127.0.0.1:1/evil.dtd\">\n" +
        "<root>hello</root>";

    private static final String BILLION_LAUGHS_PAYLOAD =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<!DOCTYPE lolz [<!ENTITY lol \"lol\"><!ENTITY lol2 \"&lol;&lol;\">]>\n" +
        "<root>&lol2;</root>";

    private static final String VALID_SWE_XML =
        "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
        "<swe:DataRecord xmlns:swe=\"http://www.opengis.net/swe/2.0\" id=\"rec-1\">\n" +
        "  <swe:field name=\"temp\">\n" +
        "    <swe:Quantity definition=\"http://sensorml.com/ont/swe/property/Temperature\">\n" +
        "      <swe:uom code=\"Cel\"/>\n" +
        "      <swe:value>21.5</swe:value>\n" +
        "    </swe:Quantity>\n" +
        "  </swe:field>\n" +
        "</swe:DataRecord>";


    @Test
    public void testXmlDocumentRejectsXxeAndDoctypePayloads()
    {
        assertThrows(DOMHelperException.class, () ->
            new XMLDocument(toStream(XXE_FILE_PAYLOAD), false));
        assertThrows(DOMHelperException.class, () ->
            new XMLDocument(toStream(XXE_EXTERNAL_DTD_PAYLOAD), false));
        assertThrows(DOMHelperException.class, () ->
            new XMLDocument(toStream(BILLION_LAUGHS_PAYLOAD), false));
        assertThrows(DOMHelperException.class, () ->
            new DOMHelper(toStream(XXE_FILE_PAYLOAD), false));
    }


    @Test
    public void testXmlDocumentDirectParseDomLsStillRejectsXxe()
    {
        XMLDocument doc = new XMLDocument();
        assertThrows(DOMHelperException.class, () ->
            doc.parseDOM_LS(toStream(XXE_FILE_PAYLOAD), false, null));
    }


    @Test
    public void testValidSweXmlParsesCleanlyWithIdsAndNamespaces() throws Exception
    {
        DOMHelper dom = new DOMHelper(toStream(VALID_SWE_XML), false);
        assertEquals("DataRecord", dom.getRootElement().getLocalName());
        assertEquals("http://www.opengis.net/swe/2.0", dom.getXmlDocument().getNSUri("swe"));
        assertNotNull(dom.getXmlDocument().getElementByID("rec-1"));
        assertEquals("21.5", dom.getElementValue("field/Quantity/value"));
    }


    @Test
    public void testStaxInputFactoryRejectsXxeAndDisablesDtd()
    {
        XMLInputFactory factory = XMLImplFinder.getStaxInputFactory();
        assertEquals(Boolean.FALSE, factory.getProperty(XMLInputFactory.SUPPORT_DTD));
        assertEquals(Boolean.FALSE, factory.getProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES));

        assertThrows(XMLStreamException.class, () -> {
            XMLStreamReader reader = factory.createXMLStreamReader(toStream(XXE_FILE_PAYLOAD));
            try
            {
                StringBuilder text = new StringBuilder();
                while (reader.hasNext())
                {
                    reader.next();
                    if (reader.isCharacters())
                        text.append(reader.getText());
                }
                assertFalse("XXE entity content must never be expanded", text.toString().contains("root:"));
            }
            finally
            {
                reader.close();
            }
        });
    }


    @Test
    public void testXmlDataParserRejectsXxeAndParsesValidRecord() throws Exception
    {
        SWEHelper swe = new SWEHelper();
        DataRecord schema = swe.createRecord()
            .name("record")
            .addField("label", swe.createText().build())
            .build();

        String xxeRecord =
            "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n" +
            "<!DOCTYPE foo [<!ENTITY xxe SYSTEM \"file:///etc/passwd\">]>\n" +
            "<record><label>&xxe;</label></record>";

        XmlDataParser badParser = new XmlDataParser();
        badParser.setDataComponents(schema);
        badParser.setInput(toStream(xxeRecord));
        assertThrows(IOException.class, badParser::parseNextBlock);
        badParser.close();

        String validRecord = "<record><label>ok-value</label></record>";
        XmlDataParser goodParser = new XmlDataParser();
        goodParser.setDataComponents(schema);
        goodParser.setInput(toStream(validRecord));
        DataBlock block = goodParser.parseNextBlock();
        goodParser.close();
        assertNotNull(block);
        assertEquals("ok-value", block.getStringValue(0));
    }


    @Test
    public void testHrefResolverBlocksDangerousSchemesRemoteByDefaultAndSsrfTargets() throws Exception
    {
        HrefResolverXML resolver = new HrefResolverXML() {
            @Override
            public void parseContent(XMLStreamReader reader) throws XMLStreamException
            {
                fail("parseContent must never be called for blocked hrefs");
            }
        };

        // Local fragment references are permitted without external I/O
        OgcPropertyImpl<String> fragmentProp = new OgcPropertyImpl<>();
        fragmentProp.setHref("#local-component-1");
        assertFalse(resolver.resolveHref(fragmentProp));

        // Dangerous local/non-HTTP schemes must always be blocked
        for (String blocked : new String[]{
            "file:///etc/passwd",
            "jar:file:///tmp/test.jar!/entry.xml",
            "ftp://example.com/sensor.xml",
            "https://example.com/sensor.xml"
        })
        {
            OgcPropertyImpl<String> prop = new OgcPropertyImpl<>();
            prop.setHref(blocked);
            assertThrows("Expected blocked href: " + blocked, ResolveException.class,
                () -> resolver.resolveHref(prop));
        }

        // Even when remote hrefs are explicitly opted in, local schemes and SSRF targets remain blocked
        String prev = System.getProperty(HrefResolverXML.ALLOW_REMOTE_HREF_PROP);
        System.setProperty(HrefResolverXML.ALLOW_REMOTE_HREF_PROP, "true");
        try
        {
            for (String ssrfTarget : new String[]{
                "file:///etc/passwd",
                "jar:file:///tmp/test.jar!/entry.xml",
                "ftp://example.com/sensor.xml",
                "http://127.0.0.1:8080/sensorhub/api",
                "http://localhost:8080/sensorhub/api",
                "http://[::1]:8080/sensorhub/api",
                "http://169.254.169.254/latest/meta-data/",
                "http://metadata.google.internal/computeMetadata/v1/",
                "http://10.0.0.1/internal",
                "http://100.64.0.1/tailscale",
                "http://user:pass@example.com/sensor.xml"
            })
            {
                OgcPropertyImpl<String> prop = new OgcPropertyImpl<>();
                prop.setHref(ssrfTarget);
                assertThrows("Expected SSRF/scheme block even with opt-in: " + ssrfTarget,
                    ResolveException.class, () -> resolver.resolveHref(prop));
            }
        }
        finally
        {
            if (prev == null)
                System.clearProperty(HrefResolverXML.ALLOW_REMOTE_HREF_PROP);
            else
                System.setProperty(HrefResolverXML.ALLOW_REMOTE_HREF_PROP, prev);
        }
    }


    @Test
    public void testSetStaxInputFactoryHardensInjectedFactory()
    {
        javax.xml.stream.XMLInputFactory prev = XMLImplFinder.getStaxInputFactory();
        try
        {
            javax.xml.stream.XMLInputFactory custom = javax.xml.stream.XMLInputFactory.newInstance();
            custom.setProperty(javax.xml.stream.XMLInputFactory.SUPPORT_DTD, Boolean.TRUE);
            XMLImplFinder.setStaxInputFactory(custom);
            assertEquals(Boolean.FALSE, XMLImplFinder.getStaxInputFactory().getProperty(javax.xml.stream.XMLInputFactory.SUPPORT_DTD));
            assertEquals(Boolean.FALSE, XMLImplFinder.getStaxInputFactory().getProperty(javax.xml.stream.XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES));
        }
        finally
        {
            XMLImplFinder.setStaxInputFactory(prev);
        }
    }


    private static ByteArrayInputStream toStream(String content)
    {
        return new ByteArrayInputStream(content.getBytes(StandardCharsets.UTF_8));
    }
}
