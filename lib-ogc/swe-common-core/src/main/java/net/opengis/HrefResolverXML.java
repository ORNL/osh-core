/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.
 
Copyright (C) 2012-2015 Sensia Software LLC. All Rights Reserved.
 
******************************* END LICENSE BLOCK ***************************/

package net.opengis;

import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.Inet4Address;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.URL;
import java.net.URLConnection;
import java.util.Locale;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLStreamException;
import javax.xml.stream.XMLStreamReader;
import org.vast.util.ResolveException;
import org.vast.xml.XMLImplFinder;


/**
 * <p>
 * Implementation of xlink resolution and parsing for remote XML content
 * </p>
 *
 * @author Alex Robin
 * @since Sep 29, 2014
 */
public abstract class HrefResolverXML implements HrefResolver
{
    /**
     * System property opting in to remote HTTP/HTTPS external {@code xlink:href}
     * resolution. Disabled by default to prevent SSRF and unexpected outbound fetches.
     */
    public static final String ALLOW_REMOTE_HREF_PROP = "org.vast.xml.allowRemoteHref";

    private static final int CONNECT_TIMEOUT_MS = 5_000;
    private static final int READ_TIMEOUT_MS = 10_000;

    URI baseURI;


    protected HrefResolverXML()
    {
    }


    protected HrefResolverXML(String baseURI)
    {
        try
        {
            this.baseURI = (baseURI == null) ? null : new URI(baseURI);
        }
        catch (URISyntaxException e)
        {
            throw new IllegalArgumentException("Invalid base URI", e);
        }
    }


    @Override
    public boolean resolveHref(OgcProperty<?> hrefProp) throws ResolveException
    {
        if (!hrefProp.hasHref())
            return false;

        String rawHref = hrefProp.getHref();
        if (rawHref == null || rawHref.trim().isEmpty())
            return false;

        // Local fragment references (#id) stay in-document and never trigger external I/O.
        if (rawHref.startsWith("#"))
            return false;

        URI resolvedURI;
        URL hrefURL;
        try
        {
            URI hrefURI = new URI(rawHref);
            resolvedURI = (baseURI == null) ? hrefURI : baseURI.resolve(hrefURI);
            validateResolvedUri(resolvedURI, rawHref);
            hrefURL = resolvedURI.toURL();
        }
        catch (ResolveException e)
        {
            throw e;
        }
        catch (Exception e)
        {
            throw new ResolveException(String.format("Cannot resolve URI '%s'", rawHref), e);
        }

        HttpURLConnection httpConn = null;
        try
        {
            URLConnection conn = hrefURL.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            if (conn instanceof HttpURLConnection)
            {
                httpConn = (HttpURLConnection)conn;
                httpConn.setInstanceFollowRedirects(false);
                int status = httpConn.getResponseCode();
                if (status >= 300 && status < 400)
                    throw new ResolveException("Redirects are not allowed while resolving xlink:href '" + rawHref + "'");
            }

            try (InputStream is = new BufferedInputStream(conn.getInputStream()))
            {
                XMLInputFactory fac = XMLInputFactory.newInstance();
                fac.setProperty(XMLInputFactory.SUPPORT_DTD, false);
                fac.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, false);
                XMLImplFinder.configureSecureStaxInputFactory(fac);
                XMLStreamReader reader = fac.createXMLStreamReader(is);
                try
                {
                    reader.nextTag();
                    parseContent(reader);
                }
                finally
                {
                    reader.close();
                }
                if (hrefProp.hasValue())
                    return true;
            }
        }
        catch (ResolveException e)
        {
            throw e;
        }
        catch (IOException e)
        {
            throw new ResolveException("Cannot access XML content at " + rawHref, e);
        }
        catch (XMLStreamException e)
        {
            throw new ResolveException("Cannot parse XML content at " + rawHref, e);
        }
        finally
        {
            if (httpConn != null)
                httpConn.disconnect();
        }

        return false;
    }


    private static void validateResolvedUri(URI uri, String rawHref) throws ResolveException
    {
        String scheme = uri.getScheme();
        if (scheme == null)
            throw new ResolveException("Missing scheme in xlink:href '" + rawHref + "'");

        String lowerScheme = scheme.toLowerCase(Locale.ROOT);
        if (!"http".equals(lowerScheme) && !"https".equals(lowerScheme))
            throw new ResolveException("Disallowed xlink:href scheme '" + scheme + "' in '" + rawHref + "'");

        if (!Boolean.getBoolean(ALLOW_REMOTE_HREF_PROP))
            throw new ResolveException("Remote external xlink:href resolution is disabled by default (set -D" +
                ALLOW_REMOTE_HREF_PROP + "=true to opt in): " + rawHref);

        if (uri.getRawUserInfo() != null)
            throw new ResolveException("Userinfo is not allowed in xlink:href '" + rawHref + "'");

        String host = uri.getHost();
        if (host == null || host.trim().isEmpty())
            throw new ResolveException("Missing host in xlink:href '" + rawHref + "'");

        String lowerHost = host.toLowerCase(Locale.ROOT);
        if (lowerHost.startsWith("[") && lowerHost.endsWith("]"))
            lowerHost = lowerHost.substring(1, lowerHost.length() - 1);
        if (lowerHost.endsWith("."))
            lowerHost = lowerHost.substring(0, lowerHost.length() - 1);

        if ("localhost".equals(lowerHost)
                || lowerHost.endsWith(".localhost")
                || "metadata.google.internal".equals(lowerHost)
                || "metadata".equals(lowerHost)
                || "169.254.169.254".equals(lowerHost))
        {
            throw new ResolveException("Blocked SSRF target host in xlink:href '" + rawHref + "'");
        }

        try
        {
            InetAddress[] addresses = InetAddress.getAllByName(lowerHost);
            if (addresses.length == 0)
                throw new ResolveException("Unable to resolve host in xlink:href '" + rawHref + "'");

            for (InetAddress address : addresses)
            {
                if (isBlockedAddress(address))
                    throw new ResolveException("Blocked non-public address target in xlink:href '" + rawHref + "'");
            }
        }
        catch (ResolveException e)
        {
            throw e;
        }
        catch (Exception e)
        {
            throw new ResolveException("Cannot validate host for xlink:href '" + rawHref + "'", e);
        }
    }


    static boolean isBlockedAddress(InetAddress address)
    {
        if (address.isAnyLocalAddress()
                || address.isLoopbackAddress()
                || address.isLinkLocalAddress()
                || address.isSiteLocalAddress()
                || address.isMulticastAddress())
        {
            return true;
        }

        byte[] bytes = address.getAddress();
        if (address instanceof Inet4Address && bytes.length == 4)
        {
            int b0 = bytes[0] & 0xFF;
            int b1 = bytes[1] & 0xFF;
            // 0.0.0.0/8 ("this" network)
            if (b0 == 0)
                return true;
            // 100.64.0.0/10 (RFC 6598 CGNAT / Tailscale / Headscale)
            if (b0 == 100 && (b1 & 0xC0) == 64)
                return true;
            // 169.254.0.0/16 (cloud metadata / link-local)
            if (b0 == 169 && b1 == 254)
                return true;
            // 127.0.0.0/8 (loopback)
            if (b0 == 127)
                return true;
        }
        else if (address instanceof Inet6Address && bytes.length == 16)
        {
            // fc00::/7 (IPv6 Unique Local Address)
            if ((bytes[0] & 0xFE) == 0xFC)
                return true;
        }

        return false;
    }


    public abstract void parseContent(XMLStreamReader reader) throws XMLStreamException;
}
