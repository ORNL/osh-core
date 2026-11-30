/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.
 
Copyright (C) 2012-2015 Sensia Software LLC. All Rights Reserved.
 
******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.service;

import static org.junit.Assert.*;
import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.Authenticator;
import java.net.PasswordAuthentication;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.concurrent.atomic.AtomicInteger;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import org.eclipse.jetty.server.Request;
import org.eclipse.jetty.server.handler.AbstractHandler;
import org.eclipse.jetty.server.handler.ContextHandler;
import org.eclipse.jetty.server.handler.HandlerCollection;
import org.eclipse.jetty.server.handler.HandlerWrapper;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.sensorhub.impl.SensorHub;
import org.sensorhub.impl.module.ModuleRegistry;
import org.sensorhub.impl.security.BasicSecurityRealmConfig;
import org.sensorhub.impl.security.BasicSecurityRealmConfig.UserConfig;
import org.sensorhub.impl.service.HttpServerConfig.AuthMethod;


public class TestHttpServer
{
    private static String USER_ID = "admin";
    private static String PASSWORD = "pwd";
    
    ModuleRegistry registry;
    
    
    @Before
    public void setup() throws Exception
    {
        System.out.println("\n*****************************");
        var hub = new SensorHub();
        hub.start();
        registry = hub.getModuleRegistry(); 
    }
    
    
    private HttpServer startServer(AuthMethod authMethod) throws Exception
    {
        HttpServerConfig config = new HttpServerConfig();
        config.autoStart = true;
        config.authMethod = authMethod;
        return startServerWithConfig(config);
    }


    private HttpServer startServerWithConfig(HttpServerConfig config) throws Exception
    {
        config.autoStart = true;
        try (var socket = new java.net.ServerSocket(0))
        {
            config.httpPort = socket.getLocalPort();
        }
        var server = (HttpServer)registry.loadModule(config);
        server.waitForState(org.sensorhub.api.module.ModuleEvent.ModuleState.STARTED, 5000);
        return server;
    }
    
    
    private void addUsers() throws Exception
    {
        BasicSecurityRealmConfig securityConfig = new BasicSecurityRealmConfig();
        securityConfig.autoStart = true;
        UserConfig user = new UserConfig();
        user.userID = USER_ID;
        user.password = PASSWORD;
        securityConfig.users.add(user);
        registry.loadModule(securityConfig);
    }
    
    
    @Test
    public void testStartServer() throws Exception
    {
        startServer(null);
    }
    
    
    @Test
    public void testDeployServlet() throws Exception
    {
        var httpServer = startServer(null);
        final String testText = "Deploying hot servlet in SensorHub works";
        
        // deploy new servlet dynamically
        httpServer.deployServlet(new HttpServlet() {
            private static final long serialVersionUID = 1L;
            @Override
            protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws ServletException
            {
                try
                {
                    resp.getOutputStream().print(testText);
                    resp.getOutputStream().flush();
                }
                catch (IOException e)
                {
                    throw new ServletException(e);
                }
            }
        }, "/junit");
        
        // connect to servlet and check response
        URL url = new URL(httpServer.getServletsBaseUrl() + "junit");
        BufferedReader reader = new BufferedReader(new InputStreamReader(url.openStream()));
        String resp = reader.readLine();
        System.out.println(resp);
        reader.close();
        
        assertTrue(resp.equals(testText));
    }
    
    
    private void testConnect(AuthMethod authMethod) throws Exception
    {
        addUsers();
        var httpServer = startServer(authMethod);
        
        // register simple authenticator
        if (authMethod != null)
        {
            //ClientAuth.createInstance("test");
            //ClientAuth.getInstance().setUser(USER_ID);
            //ClientAuth.getInstance().setPassword(PASSWORD.toCharArray());
            Authenticator.setDefault(new Authenticator() {
            @Override
            protected PasswordAuthentication getPasswordAuthentication() {
                  PasswordAuthentication pa = new PasswordAuthentication (USER_ID, PASSWORD.toCharArray());
                  return pa;
              }
            });
        }
        
        // connect to servlet and check response
        URL url = new URL(httpServer.getServletsBaseUrl() + "test");
        BufferedReader reader = new BufferedReader(new InputStreamReader(url.openStream()));
        String resp = reader.readLine();
        System.out.println(resp);
        reader.close();
        
        assertTrue(resp.equals(HttpServer.TEST_MSG));
    }
    
    
    @Test
    public void testConnectNoAuth() throws Exception
    {
        testConnect(null);
    }


    @Test
    public void testCorsAllowsAllOriginsByDefault() throws Exception
    {
        var httpServer = startServer(null);
        var response = sendCorsRequest(httpServer, "https://client.example");

        assertEquals(200, response.statusCode());
        assertEquals("https://client.example", response.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
        assertFalse("Wildcard CORS must never emit Access-Control-Allow-Credentials",
            response.headers().firstValue("Access-Control-Allow-Credentials").isPresent());
    }


    @Test
    public void testCorsAllowedOriginsWhitelist() throws Exception
    {
        HttpServerConfig config = new HttpServerConfig();
        config.corsAllowedOrigins.clear();
        config.corsAllowedOrigins.add("https://allowed.example");
        config.corsAllowedOrigins.add("https://also-allowed.example");
        var httpServer = startServerWithConfig(config);

        var allowedResponse = sendCorsRequest(httpServer, "https://allowed.example");
        assertEquals(200, allowedResponse.statusCode());
        assertEquals("https://allowed.example", allowedResponse.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
        assertEquals("true", allowedResponse.headers().firstValue("Access-Control-Allow-Credentials").orElse(null));

        var deniedResponse = sendCorsRequest(httpServer, "https://denied.example");
        assertEquals(200, deniedResponse.statusCode());
        assertFalse(deniedResponse.headers().firstValue("Access-Control-Allow-Origin").isPresent());
        assertFalse(deniedResponse.headers().firstValue("Access-Control-Allow-Credentials").isPresent());
    }


    @Test
    public void testCorsWildcardPatternDisablesAllowCredentials() throws Exception
    {
        HttpServerConfig config = new HttpServerConfig();
        config.corsAllowedOrigins.clear();
        config.corsAllowedOrigins.add("https://*.example");
        var httpServer = startServerWithConfig(config);

        var response = sendCorsRequest(httpServer, "https://sub.example");
        assertEquals(200, response.statusCode());
        assertEquals("https://sub.example", response.headers().firstValue("Access-Control-Allow-Origin").orElse(null));
        assertFalse("Wildcard origin patterns must never allow credentials",
            response.headers().firstValue("Access-Control-Allow-Credentials").isPresent());
    }


    @Test
    public void testBasicAuthRejectsCnPrefixBypass() throws Exception
    {
        addUsers();
        var httpServer = startServer(AuthMethod.BASIC);
        httpServer.addServletSecurity("/protected", true);
        httpServer.deployServlet(new HttpServlet() {
            private static final long serialVersionUID = 1L;
            @Override
            protected void doGet(HttpServletRequest req, HttpServletResponse resp) throws IOException
            {
                resp.getWriter().print("secret");
            }
        }, "/protected");

        String basicCreds = java.util.Base64.getEncoder()
            .encodeToString(("CN=" + USER_ID + ",O=ORNL:wrong-password").getBytes(java.nio.charset.StandardCharsets.UTF_8));
        var request = HttpRequest.newBuilder(URI.create(httpServer.getServletsBaseUrl() + "protected"))
            .header("Authorization", "Basic " + basicCreds)
            .build();
        var response = HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
        assertEquals(401, response.statusCode());
    }


    private HttpResponse<String> sendCorsRequest(HttpServer httpServer, String origin) throws IOException, InterruptedException
    {
        var request = HttpRequest.newBuilder(URI.create(httpServer.getServletsBaseUrl() + "test"))
            .header("Origin", origin)
            .build();
        return HttpClient.newHttpClient().send(request, HttpResponse.BodyHandlers.ofString());
    }
    
    
    @Test
    public void testRootHandlerAddedAtRuntimeDoesNotRerunServletRequests() throws Exception
    {
        // OSCAR layout: no built-in static context, a module adds a root ("/") handler at runtime
        HttpServerConfig config = new HttpServerConfig();
        config.autoStart = true;
        config.staticDocsRootUrl = null;
        var httpServer = startServerWithConfig(config);

        var rootCalls = new AtomicInteger();
        var rootContext = new ContextHandler("/");
        rootContext.setHandler(new AbstractHandler() {
            @Override
            public void handle(String target, Request baseRequest, HttpServletRequest req, HttpServletResponse resp) throws IOException
            {
                rootCalls.incrementAndGet();
                resp.setStatus(200);
                resp.getWriter().print("root");
                baseRequest.setHandled(true);
            }
        });
        // like the file server module's security handler: it wraps the root context from
        // outside, so it sees every path before the context checks its own path
        var wrapperCalls = new AtomicInteger();
        var rootWrapper = new HandlerWrapper() {
            @Override
            public void handle(String target, Request baseRequest, HttpServletRequest req, HttpServletResponse resp) throws IOException, ServletException
            {
                wrapperCalls.incrementAndGet();
                super.handle(target, baseRequest, req, resp);
            }
        };
        rootWrapper.setHandler(rootContext);
        var jetty = httpServer.getJettyServer();
        rootWrapper.setServer(jetty);
        rootWrapper.start();
        ((HandlerCollection)jetty.getHandler()).addHandler(rootWrapper);

        var client = HttpClient.newHttpClient();
        var servletResponse = client.send(HttpRequest.newBuilder(URI.create(httpServer.getServletsBaseUrl() + "test")).build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals(HttpServer.TEST_MSG, servletResponse.body());
        assertEquals("A request answered under the servlet root must not also reach a later root handler",
            0, wrapperCalls.get());
        assertEquals(0, rootCalls.get());

        var rootUrl = httpServer.getServletsBaseUrl().replaceFirst("/sensorhub/$", "/index.html");
        var rootResponse = client.send(HttpRequest.newBuilder(URI.create(rootUrl)).build(),
            HttpResponse.BodyHandlers.ofString());
        assertEquals("root", rootResponse.body());
        assertEquals(1, wrapperCalls.get());
        assertEquals(1, rootCalls.get());
    }


    @Test
    public void testConnectWithBasicAuth() throws Exception
    {
        testConnect(AuthMethod.BASIC);
    }
    
    
    @Test
    public void testConnectWithDigestAuth() throws Exception
    {
        testConnect(AuthMethod.DIGEST);
    }
    
    
    @After
    public void cleanup()
    {
        try
        {
            registry.shutdown(false, false);
        }
        catch (Exception e)
        {
            e.printStackTrace();
        }
    }
}
