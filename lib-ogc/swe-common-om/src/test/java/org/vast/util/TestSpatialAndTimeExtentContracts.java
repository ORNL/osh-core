/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.vast.util;

import static org.junit.Assert.*;
import java.io.StringReader;
import java.time.Instant;
import com.google.gson.stream.JsonReader;
import net.opengis.gml.v32.impl.EnvelopeImpl;
import org.junit.Test;
import org.vast.ogc.gml.GMLUtils;
import org.vast.ogc.gml.GeoJsonBindings;


public class TestSpatialAndTimeExtentContracts
{
    @Test
    public void testSpatialExtentEqualsHashCodeConsistency()
    {
        SpatialExtent a = new SpatialExtent();
        a.setMinX(0.0); a.setMaxX(1.0); a.setMinY(2.0); a.setMaxY(3.0);
        SpatialExtent b = new SpatialExtent();
        b.setMinX(-0.0); b.setMaxX(1.0); b.setMinY(2.0); b.setMaxY(3.0);
        assertEquals(a, b);
        assertEquals(b, a);
        assertEquals(a.hashCode(), b.hashCode());

        SpatialExtent c = new SpatialExtent();
        c.setMinX(0.0); c.setMaxX(1.0); c.setMinY(2.0); c.setMaxY(3.0);
        c.setMinZ(Double.NaN); c.setMaxZ(Double.NaN);
        SpatialExtent d = new SpatialExtent();
        d.setMinX(0.0); d.setMaxX(1.0); d.setMinY(2.0); d.setMaxY(3.0);
        d.setMinZ(Double.NaN); d.setMaxZ(Double.NaN);
        assertEquals(c, d);
        assertEquals(c.hashCode(), d.hashCode());
    }


    @Test
    public void testEnvelopeDefensiveCopiesAndNullSrsDimensionSafety()
    {
        double[] lower = new double[] { -84.5, 35.9 };
        double[] upper = new double[] { -84.0, 36.1 };
        EnvelopeImpl env = new EnvelopeImpl("EPSG:4326", lower, upper);

        // Mutating caller arrays must not affect EnvelopeImpl internal state
        lower[0] = 0.0;
        upper[1] = 0.0;
        assertEquals(-84.5, env.getLowerCorner()[0], 0.0);
        assertEquals(36.1, env.getUpperCorner()[1], 0.0);

        // Mutating returned arrays must not affect EnvelopeImpl internal state
        double[] fetchedLower = env.getLowerCorner();
        fetchedLower[0] = 99.0;
        assertEquals(-84.5, env.getLowerCorner()[0], 0.0);

        // Unsetting srsDimension must not cause unboxing NullPointerException
        env.unSetSrsDimension();
        assertFalse(env.isSetSrsDimension());
        assertEquals(2, env.getSrsDimension());

        EnvelopeImpl emptyEnv = new EnvelopeImpl();
        assertEquals(0, emptyEnv.getSrsDimension());
        try
        {
            GMLUtils.envelopeToBbox(null);
            fail("Expected IllegalArgumentException for null envelope");
        }
        catch (IllegalArgumentException expected)
        {
            assertNotNull(expected.getMessage());
        }
        try
        {
            GMLUtils.envelopeToBbox(emptyEnv);
            fail("Expected IllegalArgumentException for envelope missing corner coordinates");
        }
        catch (IllegalArgumentException expected)
        {
            assertNotNull(expected.getMessage());
        }
    }


    @Test
    public void testTimeExtentNowOperationsAndStructuralEquality()
    {
        TimeExtent now1 = TimeExtent.now();
        TimeExtent now2 = TimeExtent.now();
        assertEquals(now1, now2);
        assertEquals(now1.hashCode(), now2.hashCode());

        Instant fixedInstant = Instant.parse("2026-01-15T12:00:00Z");
        TimeExtent fixed = TimeExtent.instant(fixedInstant);
        assertNotEquals(now1, fixed);
        assertNotEquals(fixed, now1);

        // contains / intersects on 'now' extents must not throw IllegalStateException
        TimeExtent pastToNow = TimeExtent.endNow(fixedInstant);
        assertTrue(pastToNow.contains(fixed));
        assertTrue(pastToNow.intersects(now1));
        assertTrue(TimeExtent.ALL_TIMES.contains(now1));
        assertTrue(TimeExtent.ALL_TIMES.intersects(pastToNow));

        // isoStringUTC on 'now' must not throw NullPointerException
        assertEquals("now", now1.isoStringUTC(true));
        assertNotNull(now1.isoStringUTC(false));
    }


    @Test
    public void testGeoJsonBindingsEnforcesCoordinateLimit() throws Exception
    {
        System.setProperty(ParserLimits.PROP_MAX_COLLECTION_ELEMENTS, "2");
        try
        {
            String geoJson = "{\"type\":\"LineString\",\"coordinates\":[[0,0],[1,1],[2,2]]}";
            GeoJsonBindings bindings = new GeoJsonBindings();
            try
            {
                bindings.readGeometry(new JsonReader(new StringReader(geoJson)));
                fail("Expected exception when GeoJSON coordinate count exceeds configured limit");
            }
            catch (Exception expected)
            {
                assertNotNull(expected.getMessage());
            }
        }
        finally
        {
            System.clearProperty(ParserLimits.PROP_MAX_COLLECTION_ELEMENTS);
        }
    }
}
