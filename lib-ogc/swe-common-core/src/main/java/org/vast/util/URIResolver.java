/***************************** BEGIN LICENSE BLOCK ***************************

 The contents of this file are subject to the Mozilla Public License Version
 1.1 (the "License"); you may not use this file except in compliance with
 the License. You may obtain a copy of the License at
 http://www.mozilla.org/MPL/MPL-1.1.html
 
 Software distributed under the License is distributed on an "AS IS" basis,
 WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
 for the specific language governing rights and limitations under the License.
 
 The Original Code is the "SensorML DataProcessing Engine".
 
 The Initial Developer of the Original Code is the VAST team at the University of Alabama in Huntsville (UAH). <http://vast.uah.edu> Portions created by the Initial Developer are Copyright (C) 2007 the Initial Developer. All Rights Reserved. Please Contact Mike Botts <mike.botts@uah.edu> for more information.
 
 Contributor(s): 
    Alexandre Robin <robin@nsstc.uah.edu>
 
******************************* END LICENSE BLOCK ***************************/

package org.vast.util;

import java.io.*;
import java.net.*;
import java.util.Locale;
import java.util.Set;


/**
 * <p>
 * URI Resolver uses local mapping file or DNS servers
 * to resolve a URI to a URL, or simply uses the URL
 * class if the URI is already a URL.
 * </p>
 *
 * @author Alex Robin
 * @since Aug 19, 2005
 * */
public class URIResolver
{
    public static final String ALLOW_REMOTE_URI_PROP = "org.vast.util.allowRemoteUriResolution";
    private static final Set<String> ALLOWED_LOCAL_SCHEMES = Set.of(
        "file", "jar", "jrt", "bundle", "bundleresource", "resource"
    );
    private static final Set<String> ALLOWED_JAR_INNER_SCHEMES = Set.of(
        "file", "jrt", "bundle", "bundleresource", "resource"
    );

    URI uri, baseUri, resolvedUri;
    URL url;
    
    
    public URIResolver(URI uri)
    {
        this.resolvedUri = uri;
    }
    
    
    public URIResolver(URI uri, URI baseUri)
    {
        this.uri = uri;
        this.baseUri = baseUri;
        this.resolvedUri = baseUri.resolve(uri);
    }
    
    
    
    /**
     * Open the stream pointed by this uri
     * @return InputStream
     * @throws IOException
     */
    public InputStream openStream() throws IOException
    {
        resolveToUrl();
        if (!Boolean.getBoolean(ALLOW_REMOTE_URI_PROP))
        {
            validateLocalUrl(url);
        }
        return url.openStream();
    }

    private static void validateLocalUrl(URL targetUrl) throws IOException
    {
        String scheme = targetUrl.getProtocol() != null ? targetUrl.getProtocol().toLowerCase(Locale.ROOT) : "";
        if (!ALLOWED_LOCAL_SCHEMES.contains(scheme))
        {
            throw new IOException("Blocked URI stream scheme '" + scheme
                + "' (enable " + ALLOW_REMOTE_URI_PROP + "=true only when remote resolution is explicitly required)");
        }
        if ("jar".equals(scheme))
        {
            String spec = targetUrl.getFile();
            int sep = spec != null ? spec.indexOf("!/") : -1;
            if (sep <= 0)
            {
                throw new IOException("Blocked malformed jar URI stream");
            }
            URL innerUrl;
            try
            {
                innerUrl = new URL(spec.substring(0, sep));
            }
            catch (MalformedURLException e)
            {
                throw new IOException("Blocked invalid nested jar URI stream", e);
            }
            String innerScheme = innerUrl.getProtocol() != null ? innerUrl.getProtocol().toLowerCase(Locale.ROOT) : "";
            if (!ALLOWED_JAR_INNER_SCHEMES.contains(innerScheme))
            {
                throw new IOException("Blocked nested jar URI scheme '" + innerScheme
                    + "' (enable " + ALLOW_REMOTE_URI_PROP + "=true only when remote resolution is explicitly required)");
            }
            if ("file".equals(innerScheme))
            {
                validateLocalFileHost(innerUrl);
            }
        }
        else if ("file".equals(scheme))
        {
            validateLocalFileHost(targetUrl);
        }
    }

    private static void validateLocalFileHost(URL fileUrl) throws IOException
    {
        String host = fileUrl.getHost();
        if (host != null && !host.isEmpty() && !"localhost".equalsIgnoreCase(host))
        {
            throw new IOException("Blocked remote file URI host '" + host + "'");
        }
    }
    
    
    /**
     * Resolves the URI to a URL using the appropriate resolution method (depending on URI scheme)
     * @return the resolved URL
     * @throws IOException
     */
    public URL resolveToUrl() throws IOException
    {
        try
        {
            url = resolvedUri.toURL();
        }
        catch (MalformedURLException e)
        {
            URI effectiveUri = uri != null ? uri : resolvedUri;
            if (effectiveUri != null && "urn".equals(effectiveUri.getScheme()))
            {
                String path = effectiveUri.getSchemeSpecificPart();
                //String fragment = uri.getFragment();
                
                // TODO use a resource file for local and dns for delegated
                // logic to get url from uri...
                try
                {
                    if (path.equals("ogc:process:lookUpTable"))
                    {
                        url = new URL("file:///d:/Projects/NSSTC/SensorML/instances/Processes.xml#LOOK_UP_TABLE");
                    }
                    else if (path.equals("ogc:process:transform"))
                    {
                        url = new URL("file:///d:/Projects/NSSTC/SensorML/instances/Processes.xml#TRANSFORM");
                    }
                    else if (path.equals("ogc:process:llaToEcef"))
                    {
                        url = new URL("file:///d:/Projects/NSSTC/SensorML/instances/Processes.xml#LLA_TO_ECEF");
                    }
                    else if (path.equals("ogc:process:genericResponse"))
                    {
                        url = new URL("file:///d:/Projects/NSSTC/SensorML/instances/Processes.xml#GENERIC_RESPONSE");
                    }
                    else if (path.equals("ogc:process:genericGeometry"))
                    {
                        url = new URL("file:///d:/Projects/NSSTC/SensorML/instances/Processes.xml#GENERIC_GEOMETRY");
                    }
                    else
                    {
                        throw new ResolveException("Cannot resolve URI " + uri);
                    }
                }
                catch (MalformedURLException e1)
                {
                    throw new IllegalStateException(e1);
                }
            }
            else
            {
                throw new IOException("Unsupported URI scheme: " + (effectiveUri != null ? effectiveUri.getScheme() : "null"));
            }
        }
        
        return url;
    }


    public URI getResolvedUri()
    {
        return resolvedUri;
    }
}
