/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.event;

import static org.junit.Assert.*;
import java.util.ArrayList;
import java.util.List;
import org.junit.Test;
import org.sensorhub.api.event.Event;
import org.sensorhub.api.event.IEventListener;


public class TestBasicEventHandlerBounds
{
    private static final class SimpleEvent extends Event
    {
        final int seq;

        SimpleEvent(int seq)
        {
            this.seq = seq;
        }

        @Override
        public String getSourceID()
        {
            return "test-source";
        }
    }


    @Test
    public void testListenerCapacityLimitEnforcedAndUnregisterFreesSlot()
    {
        BasicEventHandler handler = new BasicEventHandler(2, 16);
        IEventListener l1 = e -> {};
        IEventListener l2 = e -> {};
        IEventListener l3 = e -> {};

        handler.registerListener(l1);
        handler.registerListener(l1); // duplicate ignored
        handler.registerListener(l2);

        try
        {
            handler.registerListener(l3);
            fail("Expected IllegalStateException when listener limit is exceeded");
        }
        catch (IllegalStateException expected)
        {
            assertTrue(expected.getMessage().contains("capacity"));
        }

        handler.unregisterListener(l1);
        handler.registerListener(l3);
        assertEquals(2, handler.listeners.size());
    }


    @Test
    public void testRecursivePublishQueueStaysBoundedDroppingOldest()
    {
        BasicEventHandler handler = new BasicEventHandler(8, 3);
        List<Integer> delivered = new ArrayList<>();

        handler.registerListener(event -> {
            int seq = ((SimpleEvent) event).seq;
            delivered.add(seq);
            if (seq == 0)
            {
                // Enqueue 5 recursive events while queue capacity is 3 -> oldest 2 dropped
                for (int i = 1; i <= 5; i++)
                    handler.publish(new SimpleEvent(i));
            }
        });

        handler.publish(new SimpleEvent(0));

        assertEquals(List.of(0, 3, 4, 5), delivered);
        assertEquals(2L, handler.droppedEventCount);
    }
}
