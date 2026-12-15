package org.sensorhub.impl.service.consys;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.lang.reflect.Proxy;
import java.util.Map;
import javax.servlet.http.HttpServletRequest;
import org.junit.Test;

public class TestRestApiServletLogging
{
    @Test
    public void ignoresXForwardedForUnlessTrustedProxyPropertyEnabled()
    {
        String previous = System.getProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP);
        try
        {
            HttpServletRequest req = mockRequest("10.0.0.5", "203.0.113.9, 10.0.0.1");

            System.clearProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP);
            assertEquals("10.0.0.5", RestApiServlet.resolveLoggedClientIp(req));

            System.setProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP, "true");
            assertEquals("203.0.113.9", RestApiServlet.resolveLoggedClientIp(req));
        }
        finally
        {
            restoreProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP, previous);
        }
    }

    @Test
    public void sanitizesControlCharactersInProxyHeadersAndLogFields()
    {
        String previous = System.getProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP);
        try
        {
            System.setProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP, "true");
            HttpServletRequest req = mockRequest("127.0.0.1", "198.51.100.7\r\nFAKE LOG ENTRY\tadmin");
            String resolved = RestApiServlet.resolveLoggedClientIp(req);
            assertFalse("CRLF must be stripped from logged client IP", resolved.contains("\r") || resolved.contains("\n"));
            assertFalse("Tab control chars must be stripped from logged client IP", resolved.contains("\t"));
            assertTrue(resolved.startsWith("198.51.100.7_"));
        }
        finally
        {
            restoreProperty(RestApiServlet.TRUST_PROXY_HEADERS_PROP, previous);
        }
    }

    @Test
    public void redactsSensitiveQueryParametersWhilePreservingOperationalFilters()
    {
        String query = "limit=50&token=secretToken123&phenomenonTime=2026-12-15Z&api_key=abc999&sig=deadbeef";
        String redacted = RestApiServlet.redactSensitiveQueryParams(query);

        assertTrue(redacted.contains("limit=50"));
        assertTrue(redacted.contains("phenomenonTime=2026-12-15Z"));
        assertTrue(redacted.contains("token=[REDACTED]"));
        assertTrue(redacted.contains("api_key=[REDACTED]"));
        assertTrue(redacted.contains("sig=[REDACTED]"));
        assertFalse(redacted.contains("secretToken123"));
        assertFalse(redacted.contains("abc999"));
        assertFalse(redacted.contains("deadbeef"));
    }

    private static HttpServletRequest mockRequest(String remoteAddr, String xff)
    {
        Map<String, String> headers = xff != null ? Map.of("X-Forwarded-For", xff) : Map.of();
        return (HttpServletRequest) Proxy.newProxyInstance(
            HttpServletRequest.class.getClassLoader(),
            new Class<?>[] { HttpServletRequest.class },
            (proxy, method, args) -> {
                if ("getRemoteAddr".equals(method.getName()))
                    return remoteAddr;
                if ("getHeader".equals(method.getName()) && args != null && args.length == 1)
                    return headers.get(args[0]);
                return null;
            });
    }

    private static void restoreProperty(String key, String previous)
    {
        if (previous == null)
            System.clearProperty(key);
        else
            System.setProperty(key, previous);
    }
}
