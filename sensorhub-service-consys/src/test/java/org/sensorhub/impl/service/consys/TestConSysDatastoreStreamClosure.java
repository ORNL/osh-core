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
import java.lang.reflect.Field;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Stream;
import com.google.gson.JsonParser;
import org.junit.Test;
import org.sensorhub.api.command.CommandData;
import org.sensorhub.api.command.CommandStatus;
import org.sensorhub.api.command.CommandStreamInfo;
import org.sensorhub.api.command.ICommandStatus;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.common.IdEncoder;
import org.sensorhub.api.common.IdEncoders;
import org.sensorhub.api.database.IObsSystemDatabase;
import org.sensorhub.api.datastore.command.ICommandStatusStore;
import org.sensorhub.api.datastore.command.ICommandStore;
import org.sensorhub.api.datastore.command.ICommandStreamStore;
import org.sensorhub.api.datastore.feature.FeatureKey;
import org.sensorhub.api.datastore.system.ISystemDescStore;
import org.sensorhub.api.datastore.system.SystemFilter;
import org.sensorhub.api.feature.FeatureId;
import org.sensorhub.api.system.ISystemWithDesc;
import org.sensorhub.impl.service.consys.client.ConSysApiClientModule;
import org.sensorhub.impl.service.consys.feature.FeatureUtils;
import org.sensorhub.impl.service.consys.resource.RequestContext;
import org.sensorhub.impl.service.consys.task.CommandBindingJson;
import org.sensorhub.impl.service.consys.task.CommandHandler;
import org.vast.data.DataBlockDouble;
import org.vast.data.QuantityImpl;
import org.vast.data.TextEncodingImpl;


public class TestConSysDatastoreStreamClosure
{
    @Test
    public void testFeatureUtilsClosesUnderlyingStoreStreams()
    {
        BigId id = BigId.fromLong(1, 42L);
        Instant t1 = Instant.now().minusSeconds(120);
        Instant t2 = Instant.now().minusSeconds(30);
        ISystemWithDesc sys1 = (ISystemWithDesc)Proxy.newProxyInstance(
            ISystemWithDesc.class.getClassLoader(),
            new Class<?>[] { ISystemWithDesc.class },
            (p, m, a) -> "getUniqueIdentifier".equals(m.getName()) ? "urn:test:sys:1" : null);
        ISystemWithDesc sys2 = (ISystemWithDesc)Proxy.newProxyInstance(
            ISystemWithDesc.class.getClassLoader(),
            new Class<?>[] { ISystemWithDesc.class },
            (p, m, a) -> "getUniqueIdentifier".equals(m.getName()) ? "urn:test:sys:2" : null);

        var entry1 = Map.entry(new FeatureKey(id, t1), sys1);
        var entry2 = Map.entry(new FeatureKey(id, t2), sys2);
        var closeCount = new AtomicInteger();

        ISystemDescStore store = (ISystemDescStore)Proxy.newProxyInstance(
            ISystemDescStore.class.getClassLoader(),
            new Class<?>[] { ISystemDescStore.class },
            (p, m, a) -> {
                if ("filterBuilder".equals(m.getName()))
                    return new SystemFilter.Builder();
                if ("selectEntries".equals(m.getName()))
                    return Stream.of(entry1, entry2).onClose(closeCount::incrementAndGet);
                return null;
            });

        FeatureKey closestKey = FeatureUtils.getClosestKeyToNow(store, id);
        assertNotNull(closestKey);
        assertEquals(t2, closestKey.getValidStartTime());
        assertEquals(1, closeCount.get());

        ISystemWithDesc closestVal = FeatureUtils.getClosestToNow(store, id);
        assertSame(sys2, closestVal);
        assertEquals(2, closeCount.get());

        try (var filtered = FeatureUtils.keepOnlyClosestToNow(
                Stream.of(entry1, entry2).onClose(closeCount::incrementAndGet)))
        {
            assertEquals(1, filtered.count());
        }
        assertEquals(3, closeCount.get());
    }


    @Test
    public void testCommandBindingJsonClosesStatusStream() throws Exception
    {
        BigId csId = BigId.fromLong(1, 7L);
        BigId cmdId = BigId.fromLong(1, 99L);
        var paramStruct = new QuantityImpl();
        paramStruct.setName("level");
        var csInfo = new CommandStreamInfo.Builder()
            .withName("ctrl")
            .withSystem(new FeatureId(BigId.fromLong(1, 1L), "urn:test:sys"))
            .withRecordDescription(paramStruct)
            .withRecordEncoding(new TextEncodingImpl())
            .build();

        var statusCloseCount = new AtomicInteger();
        ICommandStatus latestStatus = CommandStatus.completed(cmdId);

        ICommandStatusStore statusStore = (ICommandStatusStore)Proxy.newProxyInstance(
            ICommandStatusStore.class.getClassLoader(),
            new Class<?>[] { ICommandStatusStore.class },
            (p, m, a) -> {
                if ("select".equals(m.getName()))
                    return Stream.of(latestStatus).onClose(statusCloseCount::incrementAndGet);
                return null;
            });

        ICommandStreamStore streamStore = (ICommandStreamStore)Proxy.newProxyInstance(
            ICommandStreamStore.class.getClassLoader(),
            new Class<?>[] { ICommandStreamStore.class },
            (p, m, a) -> "get".equals(m.getName()) ? csInfo : null);

        ICommandStore cmdStore = (ICommandStore)Proxy.newProxyInstance(
            ICommandStore.class.getClassLoader(),
            new Class<?>[] { ICommandStore.class },
            (p, m, a) -> {
                if ("getStatusReports".equals(m.getName()))
                    return statusStore;
                if ("getCommandStreams".equals(m.getName()))
                    return streamStore;
                return null;
            });

        IdEncoder simpleEncoder = new IdEncoder() {
            @Override public String encodeID(BigId id) { return "id-" + id.getIdAsLong(); }
            @Override public BigId decodeID(String encodedID) { return cmdId; }
        };
        IdEncoders encoders = (IdEncoders)Proxy.newProxyInstance(
            IdEncoders.class.getClassLoader(),
            new Class<?>[] { IdEncoders.class },
            (p, m, a) -> simpleEncoder);

        var baos = new ByteArrayOutputStream();
        var ctx = new RequestContext(baos);
        var ctxData = new CommandHandler.CommandHandlerContextData();
        ctxData.csInfo = csInfo;
        ctx.setData(ctxData);
        ctx.setParent(null, "id-7", csId);

        var binding = new CommandBindingJson(ctx, encoders, false, cmdStore);
        var params = new DataBlockDouble(1);
        params.setDoubleValue(0, 3.5);
        var cmd = new CommandData.Builder()
            .withCommandStream(csId)
            .withIssueTime(Instant.now())
            .withSender("tester")
            .withParams(params)
            .build();

        binding.serialize(cmdId, cmd, false);
        assertEquals(1, statusCloseCount.get());
        var serialized = JsonParser.parseString(baos.toString(StandardCharsets.UTF_8)).getAsJsonObject();
        assertEquals("COMPLETED", serialized.get("currentStatus").getAsString());
    }


    @Test
    public void testConSysApiClientCheckSubSystemsClosesStream() throws Exception
    {
        var closeCount = new AtomicInteger();
        ISystemDescStore sysStore = (ISystemDescStore)Proxy.newProxyInstance(
            ISystemDescStore.class.getClassLoader(),
            new Class<?>[] { ISystemDescStore.class },
            (p, m, a) -> {
                if ("selectEntries".equals(m.getName()))
                    return Stream.<Map.Entry<FeatureKey, ISystemWithDesc>>empty()
                        .onClose(closeCount::incrementAndGet);
                return null;
            });

        IObsSystemDatabase dbView = (IObsSystemDatabase)Proxy.newProxyInstance(
            IObsSystemDatabase.class.getClassLoader(),
            new Class<?>[] { IObsSystemDatabase.class },
            (p, m, a) -> "getSystemDescStore".equals(m.getName()) ? sysStore : null);

        class TestableClientModule extends ConSysApiClientModule {
            void runCheckSubSystems(SystemRegInfo info) {
                super.checkSubSystems(info);
            }
        }

        var module = new TestableClientModule();
        Field dbField = ConSysApiClientModule.class.getDeclaredField("dataBaseView");
        dbField.setAccessible(true);
        dbField.set(module, dbView);

        var parentInfo = new ConSysApiClientModule.SystemRegInfo();
        Field idField = ConSysApiClientModule.SystemRegInfo.class.getDeclaredField("internalID");
        idField.setAccessible(true);
        idField.set(parentInfo, BigId.fromLong(1, 10L));

        module.runCheckSubSystems(parentInfo);
        assertEquals(1, closeCount.get());
    }
}
