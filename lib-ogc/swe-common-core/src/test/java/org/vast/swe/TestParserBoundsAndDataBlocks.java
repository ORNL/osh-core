/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.vast.swe;

import static org.junit.Assert.*;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.StringReader;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import com.google.gson.stream.JsonReader;
import net.opengis.swe.v20.DataArray;
import net.opengis.swe.v20.DataBlock;
import net.opengis.swe.v20.DataRecord;
import net.opengis.swe.v20.DataType;
import org.junit.Test;
import org.vast.data.DataArrayImpl;
import org.vast.data.DataBlockBoolean;
import org.vast.data.DataBlockDouble;
import org.vast.data.DataBlockMixed;
import org.vast.data.DataRecordImpl;
import org.vast.data.QuantityImpl;
import org.vast.json.JsonReaderWithBuffer;
import org.vast.json.JsonStreamReader;
import org.vast.swe.fast.TextDataParser;
import org.vast.unit.Unit;
import org.vast.unit.UnitParserUCUM;
import org.vast.util.ParserLimits;
import org.vast.util.URIResolver;


public class TestParserBoundsAndDataBlocks
{
    @Test
    public void testDataArrayRejectsOverflowAndExcessiveAtomCount()
    {
        SWEHelper fac = new SWEHelper();
        DataRecord elem = fac.createRecord()
            .addField("a", fac.createQuantity())
            .addField("b", fac.createQuantity())
            .build();
        DataArrayImpl array = new DataArrayImpl();
        array.setElementType("item", elem);
        array.setElementCount(fac.createCount().value(1).build());
        array.assignNewDataBlock();

        try
        {
            array.updateSize(Integer.MAX_VALUE);
            fail("Expected IllegalArgumentException for overflowing atom count");
        }
        catch (IllegalArgumentException expected)
        {
            assertTrue(expected.getMessage().contains("exceeds maximum"));
        }

        System.setProperty(ParserLimits.PROP_MAX_ARRAY_ATOMS, "10");
        try
        {
            array.updateSize(6); // 6 * 2 = 12 > 10
            fail("Expected IllegalArgumentException when array exceeds configured atom limit");
        }
        catch (IllegalArgumentException expected)
        {
            assertTrue(expected.getMessage().contains("exceeds maximum"));
        }
        finally
        {
            System.clearProperty(ParserLimits.PROP_MAX_ARRAY_ATOMS);
        }

        array.updateSize(3);
        assertEquals(3, array.getComponentCount());
    }


    @Test
    public void testDataBlockSetUnderlyingObjectResetsStartIndex()
    {
        class OffsetDoubleBlock extends DataBlockDouble
        {
            private static final long serialVersionUID = 1L;
            OffsetDoubleBlock(int size) { super(size); }
            void setStartIndex(int idx) { this.startIndex = idx; }
            int getStartIndex() { return this.startIndex; }
        }
        class OffsetBooleanBlock extends DataBlockBoolean
        {
            private static final long serialVersionUID = 1L;
            OffsetBooleanBlock(int size) { super(size); }
            void setStartIndex(int idx) { this.startIndex = idx; }
            int getStartIndex() { return this.startIndex; }
        }

        OffsetDoubleBlock dbl = new OffsetDoubleBlock(2);
        dbl.setUnderlyingObject(new double[] { 10.0, 20.0, 30.0, 40.0 });
        dbl.setStartIndex(2);
        assertEquals(30.0, dbl.getDoubleValue(0), 0.0);

        dbl.setUnderlyingObject(new double[] { 1.5, 2.5 });
        assertEquals(0, dbl.getStartIndex());
        assertEquals(1.5, dbl.getDoubleValue(0), 0.0);
        assertEquals(2.5, dbl.getDoubleValue(1), 0.0);

        OffsetBooleanBlock bools = new OffsetBooleanBlock(2);
        bools.setUnderlyingObject(new boolean[] { false, false, true, false });
        bools.setStartIndex(2);
        assertTrue(bools.getBooleanValue(0));

        bools.setUnderlyingObject(new boolean[] { true, false });
        assertEquals(0, bools.getStartIndex());
        assertTrue(bools.getBooleanValue(0));
        assertFalse(bools.getBooleanValue(1));
    }


    @Test
    public void testDataRecordRejectsUndersizedMixedDataBlock()
    {
        DataRecordImpl record = new DataRecordImpl(2);
        record.addField("f1", new QuantityImpl(DataType.DOUBLE));
        record.addField("f2", new QuantityImpl(DataType.DOUBLE));

        DataBlockMixed shortBlock = new DataBlockMixed(1);
        shortBlock.setBlock(0, new DataBlockDouble(1));

        try
        {
            record.setData(shortBlock);
            fail("Expected IllegalArgumentException for undersized DataBlockMixed");
        }
        catch (IllegalArgumentException expected)
        {
            assertTrue(expected.getMessage().contains("smaller than record field count"));
        }
    }


    @Test
    public void testTextDataParserStripsLeadingUtf8Bom() throws Exception
    {
        SWEHelper fac = new SWEHelper();
        DataRecord rec = fac.createRecord()
            .addField("v1", fac.createQuantity())
            .addField("v2", fac.createQuantity())
            .build();

        TextDataParser parser = new TextDataParser();
        parser.setDataComponents(rec);
        parser.setDataEncoding(fac.newTextEncoding(",", "\n"));
        byte[] payload = "\uFEFF12.5,34.25\n".getBytes(StandardCharsets.UTF_8);
        parser.setInput(new ByteArrayInputStream(payload));

        DataBlock blk = parser.parseNextBlock();
        assertNotNull(blk);
        assertEquals(12.5, blk.getDoubleValue(0), 1e-9);
        assertEquals(34.25, blk.getDoubleValue(1), 1e-9);
    }


    @Test
    public void testJsonReaderBufferEnforcesMemberBound() throws Exception
    {
        System.setProperty(ParserLimits.PROP_MAX_BUFFERED_JSON_MEMBERS, "2");
        try
        {
            JsonReaderWithBuffer reader = new JsonReaderWithBuffer(
                new JsonReader(new StringReader("{\"a\":1,\"b\":2,\"c\":3}")));
            reader.beginObject();
            reader.buffer(reader.nextName());
            reader.buffer(reader.nextName());
            try
            {
                reader.buffer(reader.nextName());
                fail("Expected IllegalStateException when buffered JSON member limit is exceeded");
            }
            catch (IllegalStateException expected)
            {
                assertTrue(expected.getMessage().contains("exceeds maximum"));
            }
        }
        finally
        {
            System.clearProperty(ParserLimits.PROP_MAX_BUFFERED_JSON_MEMBERS);
        }
    }


    @Test
    public void testJsonStreamReaderEnforcesAttributeBound() throws Exception
    {
        System.setProperty(ParserLimits.PROP_MAX_JSON_ATTRIBUTES, "2");
        try
        {
            String json = "{\"root\":{\"a\":\"1\",\"b\":\"2\",\"c\":\"3\"}}";
            JsonStreamReader reader = new JsonStreamReader(
                new ByteArrayInputStream(json.getBytes(StandardCharsets.UTF_8)), StandardCharsets.UTF_8)
            {
                @Override
                protected boolean isXmlAttribute(String name)
                {
                    return !"root".equals(name);
                }
            };
            try
            {
                while (reader.hasNext())
                    reader.next();
                fail("Expected JsonStreamException when JSON attribute limit is exceeded");
            }
            catch (Exception expected)
            {
                assertNotNull(expected.getMessage());
            }
        }
        finally
        {
            System.clearProperty(ParserLimits.PROP_MAX_JSON_ATTRIBUTES);
        }
    }


    @Test
    public void testDataInputStreamsReadAsciiHandlesEofCleanly() throws Exception
    {
        byte[] valid = "hello\0".getBytes(StandardCharsets.US_ASCII);
        assertEquals("hello", new DataInputStreamBI(new ByteArrayInputStream(valid)).readASCII());
        assertEquals("hello", new DataInputStreamLI(new ByteArrayInputStream(valid)).readASCII());

        byte[] truncated = "hello".getBytes(StandardCharsets.US_ASCII); // no null terminator
        try
        {
            new DataInputStreamBI(new ByteArrayInputStream(truncated)).readASCII();
            fail("Expected EOFException on unterminated ASCII stream (BI)");
        }
        catch (java.io.EOFException expected)
        {
            assertNotNull(expected.getMessage());
        }

        try
        {
            new DataInputStreamLI(new ByteArrayInputStream(truncated)).readASCII();
            fail("Expected EOFException on unterminated ASCII stream (LI)");
        }
        catch (java.io.EOFException expected)
        {
            assertNotNull(expected.getMessage());
        }
    }


    @Test
    public void testUnitTableIsUnmodifiableAndExponentBounded()
    {
        UnitParserUCUM parser = new UnitParserUCUM();
        try
        {
            parser.getUnitTable().put("custom", new Unit());
            fail("Expected UnsupportedOperationException when mutating unit table");
        }
        catch (UnsupportedOperationException expected)
        {
            // expected
        }

        try
        {
            parser.getUnit("10*500");
            fail("Expected IllegalArgumentException for out-of-range power-of-10 exponent");
        }
        catch (IllegalArgumentException expected)
        {
            assertNotNull(expected.getMessage());
        }

        try
        {
            Unit m = parser.getUnit("m");
            m.power(500.0);
            fail("Expected IllegalArgumentException for out-of-range Unit.power exponent");
        }
        catch (IllegalArgumentException expected)
        {
            assertNotNull(expected.getMessage());
        }

        Unit u = parser.getUnit("km");
        assertNotNull(u);
        assertEquals(1000.0, u.getScaleToSI(), 1e-9);
    }


    @Test
    public void testUriResolverRejectsDisallowedRemoteSchemesByDefault() throws Exception
    {
        for (String blocked : new String[] {
            "http://example.org/resource.xml",
            "jar:http://example.org/bundle.jar!/schema.xml",
            "jar:https://example.org/bundle.jar!/schema.xml",
            "jar:jar:file:///tmp/a.jar!/b.jar!/schema.xml",
            "jar:file:///tmp/missing-separator.jar",
            "file://remote.example.org/share/resource.xml"
        })
        {
            URIResolver resolver = new URIResolver(URI.create(blocked));
            try
            {
                resolver.openStream();
                fail("Expected IOException for disallowed URI: " + blocked);
            }
            catch (IOException expected)
            {
                assertNotNull(expected.getMessage());
            }
        }
    }


    @Test
    public void testSiblingDataBlocksValidateUnderlyingObjectAndResetStartIndex()
    {
        org.vast.data.DataBlockInt intBlk = new org.vast.data.DataBlockInt(4);
        intBlk.setUnderlyingObject(new int[] { 10, 20 });
        assertEquals(2, intBlk.getAtomCount());
        assertEquals(10, intBlk.getIntValue(0));

        org.vast.data.DataBlockFloat floatBlk = new org.vast.data.DataBlockFloat(4);
        floatBlk.setUnderlyingObject(new float[] { 1.5f });
        assertEquals(1, floatBlk.getAtomCount());
        assertEquals(1.5f, floatBlk.getFloatValue(0), 1e-6f);

        org.vast.data.DataBlockString strBlk = new org.vast.data.DataBlockString(2);
        strBlk.setUnderlyingObject(new String[] { "a", "b" });
        assertEquals("a", strBlk.getStringValue(0));

        org.vast.data.AbstractDataBlock[] blocks = new org.vast.data.AbstractDataBlock[] {
            new org.vast.data.DataBlockByte(1),
            new org.vast.data.DataBlockUByte(1),
            new org.vast.data.DataBlockShort(1),
            new org.vast.data.DataBlockUShort(1),
            new org.vast.data.DataBlockInt(1),
            new org.vast.data.DataBlockUInt(1),
            new org.vast.data.DataBlockLong(1),
            new org.vast.data.DataBlockFloat(1),
            new org.vast.data.DataBlockString(1),
            new org.vast.data.DataBlockDateTime(1),
            new org.vast.data.DataBlockInstant(1),
            new org.vast.data.DataBlockCompressed(),
            new org.vast.data.DataBlockMixed(),
            new org.vast.data.DataBlockTuple(),
            new org.vast.data.DataBlockParallel(),
            new org.vast.data.DataBlockList(false)
        };
        for (org.vast.data.AbstractDataBlock blk : blocks)
        {
            try
            {
                blk.setUnderlyingObject(new Object());
                fail("Expected IllegalArgumentException for wrong underlying object on " + blk.getClass().getSimpleName());
            }
            catch (IllegalArgumentException expected)
            {
                assertNotNull(expected.getMessage());
            }
        }
    }

    @Test
    public void testUnitParserRejectsOversizedAndNullExpressions()
    {
        org.vast.unit.UnitParserUCUM parser = new org.vast.unit.UnitParserUCUM();
        assertNotNull(parser.getUnit("m/s"));

        try
        {
            parser.getUnit(null);
            fail("Expected IllegalArgumentException for null UCUM expression");
        }
        catch (IllegalArgumentException expected)
        {
            assertNotNull(expected.getMessage());
        }

        String oversized = "m.".repeat(300) + "s";
        try
        {
            parser.getUnit(oversized);
            fail("Expected IllegalArgumentException for oversized UCUM expression");
        }
        catch (IllegalArgumentException expected)
        {
            assertTrue("Error summary must remain bounded", expected.getMessage().length() < 256);
        }
        assertFalse(org.vast.unit.UnitParserUCUM.isValidUnit(oversized));
    }
}
