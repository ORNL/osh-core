/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

Copyright (C) 2026 Sensia Software LLC. All Rights Reserved.

******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.datastore.view;

import static org.junit.Assert.*;
import org.junit.Test;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.data.DataStreamInfo;
import org.sensorhub.api.datastore.command.CommandFilter;
import org.sensorhub.api.datastore.command.CommandStreamFilter;
import org.sensorhub.api.datastore.command.CommandStreamKey;
import org.sensorhub.api.datastore.feature.FeatureKey;
import org.sensorhub.api.datastore.obs.DataStreamFilter;
import org.sensorhub.api.datastore.obs.DataStreamKey;
import org.sensorhub.api.datastore.obs.ObsFilter;
import org.sensorhub.api.feature.FeatureId;
import org.sensorhub.impl.datastore.mem.InMemorySystemStateDatabase;
import org.sensorhub.impl.system.wrapper.SystemWrapper;
import org.vast.data.TextEncodingImpl;
import org.vast.sensorML.SimpleProcessImpl;
import org.vast.swe.SWEHelper;


/**
 * Verifies that filtered datastore views under {@link ObsSystemDatabaseView}
 * return {@code null} cleanly instead of throwing {@link NullPointerException}
 * when an underlying datastream, system, or command stream is deleted concurrently.
 */
public class TestObsSystemDatabaseViewNullLookup
{
    @Test
    public void testGetReturnsNullWithoutNpeWhenDataStreamDeletedUnderFilteredView() throws Exception
    {
        var db = new InMemorySystemStateDatabase(1);

        var proc = new SimpleProcessImpl();
        proc.setUniqueIdentifier("urn:test:sys:01");
        proc.setName("Test System");
        FeatureKey sysKey = db.getSystemDescStore().add(new SystemWrapper(proc));

        var swe = new SWEHelper();
        var record = swe.createRecord()
            .name("out1")
            .addField("val", swe.createQuantity().definition("http://example.org/prop/count").build())
            .build();
        var dsInfo = new DataStreamInfo.Builder()
            .withSystem(new FeatureId(sysKey.getInternalID(), proc.getUniqueIdentifier()))
            .withName("Output 1")
            .withRecordDescription(record)
            .withRecordEncoding(new TextEncodingImpl())
            .build();
        DataStreamKey dsKey = db.getDataStreamStore().add(dsInfo);

        var obsFilter = new ObsFilter.Builder()
            .withDataStreams(new DataStreamFilter.Builder()
                .withOutputNames("out1")
                .withObservedProperties("http://example.org/prop/count")
                .withKeywords("Output")
                .build())
            .build();
        var cmdFilter = new CommandFilter.Builder()
            .withCommandStreams(new CommandStreamFilter.Builder()
                .withControlInputNames("cmd1")
                .build())
            .build();

        var view = new ObsSystemDatabaseView(db, obsFilter, cmdFilter);

        // Present before deletion
        assertNotNull(view.getDataStreamStore().get(dsKey));

        // Remove underlying datastream (simulating concurrent admin delete)
        assertNotNull(db.getDataStreamStore().remove(dsKey));

        // Filtered view lookups for deleted/missing resources must return null, never NPE
        assertNull(view.getDataStreamStore().get(dsKey));
        assertNull(view.getSystemDescStore().get(new FeatureKey(BigId.fromLong(1, 99999L))));
        assertNull(view.getCommandStore().getCommandStreams().get(new CommandStreamKey(BigId.fromLong(1, 99999L))));
    }
}
