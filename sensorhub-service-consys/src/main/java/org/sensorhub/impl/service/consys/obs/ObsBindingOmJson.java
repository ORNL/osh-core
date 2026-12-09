/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.
 
Copyright (C) 2020 Sensia Software LLC. All Rights Reserved.
 
******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.service.consys.obs;

import static org.sensorhub.impl.service.consys.SWECommonUtils.OM_COMPONENTS_FILTER;
import java.io.IOException;
import java.io.OutputStream;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.sensorhub.api.common.BigId;
import org.sensorhub.api.common.IdEncoders;
import org.sensorhub.api.data.IDataStreamInfo;
import org.sensorhub.api.data.IObsData;
import org.sensorhub.api.data.ObsData;
import org.sensorhub.api.datastore.obs.DataStreamKey;
import org.sensorhub.api.datastore.obs.IObsStore;
import org.sensorhub.impl.service.consys.ResourceParseException;
import org.sensorhub.impl.service.consys.SWECommonUtils;
import org.sensorhub.impl.service.consys.ServiceErrors;
import org.sensorhub.impl.service.consys.obs.ObsHandler.ObsHandlerContextData;
import org.sensorhub.impl.service.consys.resource.PropertyFilter;
import org.sensorhub.impl.service.consys.resource.RequestContext;
import org.sensorhub.impl.service.consys.resource.ResourceBindingJson;
import org.sensorhub.impl.service.consys.resource.ResourceLink;
import org.sensorhub.utils.SWEDataUtils;
import org.vast.cdm.common.DataStreamWriter;
import org.vast.swe.BinaryDataWriter;
import org.vast.swe.ScalarIndexer;
import org.vast.swe.fast.JsonDataParserGson;
import org.vast.swe.fast.JsonDataWriterGson;
import org.vast.util.ReaderException;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;


public class ObsBindingOmJson extends ResourceBindingJson<BigId, IObsData>
{
    ObsHandlerContextData contextData;
    IObsStore obsStore;
    JsonDataParserGson resultReader;
    Map<BigId, DataStreamWriter> resultWriters;
    Set<BigId> missingDataStreams;
    ScalarIndexer timeStampIndexer;

    
    public ObsBindingOmJson(RequestContext ctx, IdEncoders idEncoders, boolean forReading, IObsStore obsStore) throws IOException
    {
        super(ctx, idEncoders, forReading);
        this.contextData = (ObsHandlerContextData)ctx.getData();
        this.obsStore = obsStore;
        
        if (forReading)
        {
            if (contextData == null || contextData.dsInfo == null || contextData.dsInfo.getRecordStructure() == null)
                throw ServiceErrors.notFound();
            resultReader = getSweCommonParser(contextData.dsInfo, reader);
            resultReader.setRenewDataBlock(true);
            timeStampIndexer = SWEDataUtils.getTimeStampIndexer(contextData.dsInfo.getRecordStructure());
        }
        else
        {
            this.resultWriters = new HashMap<>();
            
            // init result writer only in case of single datastream
            // otherwise we'll do it later
            if (contextData != null && contextData.dsInfo != null)
            {
                var resultWriter = getSweCommonWriter(contextData.dsInfo, writer, ctx.getPropertyFilter());
                if (resultWriter != null && ctx.getParentID() != null)
                    resultWriters.put(ctx.getParentID(), resultWriter);
            }
        }
    }
    
    
    @Override
    public IObsData deserialize(JsonReader reader) throws IOException
    {
        // if array, prepare to parse first element
        if (reader.peek() == JsonToken.BEGIN_ARRAY)
            reader.beginArray();
        
        if (reader.peek() == JsonToken.END_DOCUMENT || !reader.hasNext())
            return null;
        
        var obs = new ObsData.Builder()
            .withDataStream(contextData.dsID);
        
        try
        {
            reader.beginObject();
            
            while (reader.hasNext())
            {
                var propName = reader.nextName();
                
                if ("phenomenonTime".equals(propName))
                    obs.withPhenomenonTime(OffsetDateTime.parse(reader.nextString()).toInstant());
                else if ("resultTime".equals(propName))
                    obs.withResultTime(OffsetDateTime.parse(reader.nextString()).toInstant());
                else if ("foi@id".equals(propName))
                {
                    try
                    {
                        var foiID = idEncoders.getFoiIdEncoder().decodeID(reader.nextString());
                        obs.withFoi(foiID);
                    }
                    catch (IllegalArgumentException e)
                    {
                        throw ServiceErrors.badRequest("Invalid FOI ID");
                    }
                }
                else if ("result".equals(propName))
                {
                    var result = resultReader.parseNextBlock();
                    obs.withResult(result);
                }
                else
                    reader.skipValue();
            }
            
            reader.endObject();
        }
        catch (DateTimeParseException e)
        {
            throw new ResourceParseException(INVALID_JSON_ERROR_MSG + "Invalid ISO8601 date/time at " + reader.getPath());
        }
        catch (IllegalStateException | ReaderException e)
        {
            throw new ResourceParseException(INVALID_JSON_ERROR_MSG + e.getMessage());
        }
        
        if (contextData.foiId != null && contextData.foiId != BigId.NONE)
            obs.withFoi(contextData.foiId);
        
        var newObs = obs.build();
        
        // set timestamp in result data if present in schema
        if (timeStampIndexer != null)
        {
            var phenomenonTimeIdx = timeStampIndexer.getDataIndex(newObs.getResult());
            newObs.getResult().setDoubleValue(phenomenonTimeIdx, newObs.getPhenomenonTime().toEpochMilli() / 1000.0);
        }
        
        return newObs;
    }


    @Override
    public void serialize(BigId key, IObsData obs, boolean showLinks, JsonWriter writer) throws IOException
    {
        if (obs == null)
            return;

        // resolve result writer before emitting any JSON tokens so a concurrently deleted
        // datastream can be skipped cleanly in collection/stream polls or return 404 for
        // single-observation lookups without writing partial JSON or throwing NPE
        var resultWriter = resolveResultWriter(obs.getDataStreamID(), writer);
        if (resultWriter == null)
        {
            if (isCollection || ctx.isStreamRequest())
            {
                if (!ctx.isClientSide() && ctx.getLogger() != null)
                    ctx.getLogger().debug("Skipping observation for deleted or missing datastream {}", obs.getDataStreamID());
                return;
            }
            throw ServiceErrors.notFound();
        }

        writer.beginObject();
        
        if (key != null)
        {
            var obsId = idEncoders.getObsIdEncoder().encodeID(key);
            writer.name("id").value(obsId);
        }
        
        if (!ctx.isClientSide())
        {
            var dsId = idEncoders.getDataStreamIdEncoder().encodeID(obs.getDataStreamID());
            writer.name("datastream@id").value(dsId);
        }
        
        if (obs.hasFoi())
        {
            var foiId = idEncoders.getFoiIdEncoder().encodeID(obs.getFoiID());
            writer.name("foi@id").value(foiId);
        }
        
        writer.name("phenomenonTime").value(obs.getPhenomenonTime().toString());
        writer.name("resultTime").value(obs.getResultTime().toString());
        
        // write result data using resolved result writer
        writer.name("result");
        
        // write if JSON is supported, otherwise print warning message
        if (resultWriter instanceof JsonDataWriterGson)
            resultWriter.write(obs.getResult());
        else
            writer.value("Compressed binary result not shown in JSON");
        
        writer.endObject();
        writer.flush();
    }
    
    
    protected JsonWriter getJsonWriter(OutputStream os, PropertyFilter propFilter) throws IOException
    {
        var writer = super.getJsonWriter(os, propFilter);
        writer.setSerializeNulls(true);
        return writer;
    }


    protected DataStreamWriter resolveResultWriter(BigId dsID, JsonWriter writer)
    {
        if (dsID == null)
            return null;

        var resultWriter = resultWriters.get(dsID);
        if (resultWriter != null)
            return resultWriter;

        if (missingDataStreams != null && missingDataStreams.contains(dsID))
            return null;

        resultWriter = getSweCommonWriter(dsID, writer, ctx.getPropertyFilter());
        if (resultWriter != null)
            resultWriters.put(dsID, resultWriter);
        else
        {
            if (missingDataStreams == null)
                missingDataStreams = new HashSet<>();
            missingDataStreams.add(dsID);
        }

        return resultWriter;
    }
    
    
    protected DataStreamWriter getSweCommonWriter(BigId dsID, JsonWriter writer, PropertyFilter propFilter)
    {
        if (dsID == null || obsStore == null)
            return null;
        var dataStreamStore = obsStore.getDataStreams();
        if (dataStreamStore == null)
            return null;
        var dsInfo = dataStreamStore.get(new DataStreamKey(dsID));
        return getSweCommonWriter(dsInfo, writer, propFilter);
    }
    
    
    protected DataStreamWriter getSweCommonWriter(IDataStreamInfo dsInfo, JsonWriter writer, PropertyFilter propFilter)
    {
        if (dsInfo == null || dsInfo.getRecordStructure() == null)
            return null;

        if (!SWECommonUtils.allowNonBinaryFormat(dsInfo.getRecordStructure(), dsInfo.getRecordEncoding()))
            return new BinaryDataWriter();
        
        // create JSON SWE writer
        var sweWriter = new JsonDataWriterGson(writer);
        sweWriter.setDataComponents(dsInfo.getRecordStructure());
        
        // filter out components that are already included in O&M
        sweWriter.setDataComponentFilter(OM_COMPONENTS_FILTER);
        return sweWriter;
    }
    
    
    protected JsonDataParserGson getSweCommonParser(IDataStreamInfo dsInfo, JsonReader reader)
    {
        // create JSON SWE parser
        var sweParser = new JsonDataParserGson(reader);
        sweParser.setDataComponents(dsInfo.getRecordStructure());
        
        // filter out components that are already included in O&M
        sweParser.setDataComponentFilter(OM_COMPONENTS_FILTER);
        return sweParser;
    }


    @Override
    public void startCollection() throws IOException
    {
        isCollection = true;
        if (reader != null)
            startJsonCollection(reader);
        else
            startJsonCollection(writer);
    }


    @Override
    public void endCollection(Collection<ResourceLink> links) throws IOException
    {
        endJsonCollection(writer, links);
    }
}
