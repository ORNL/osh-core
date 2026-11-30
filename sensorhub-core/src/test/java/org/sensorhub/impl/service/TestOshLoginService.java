/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.

******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.service;

import static org.junit.Assert.*;
import java.lang.reflect.Proxy;
import java.math.BigInteger;
import java.security.Principal;
import java.security.PublicKey;
import java.security.cert.CertificateExpiredException;
import java.security.cert.X509Certificate;
import java.util.Collection;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javax.security.auth.x500.X500Principal;
import javax.servlet.ServletRequest;
import org.eclipse.jetty.server.UserIdentity;
import org.junit.Before;
import org.junit.Test;
import org.sensorhub.api.security.IPermissionPath;
import org.sensorhub.api.security.ISecurityManager;
import org.sensorhub.api.security.IUserInfo;


public class TestOshLoginService
{
    private OshLoginService loginService;


    @Before
    public void setup()
    {
        Map<String, IUserInfo> users = new HashMap<>();
        users.put("admin", new StubUserInfo("admin", "super-secret", List.of("admin")));
        users.put("bob", new StubUserInfo("bob", "bob-pass", List.of("viewer")));

        ISecurityManager secMgr = (ISecurityManager)Proxy.newProxyInstance(
            ISecurityManager.class.getClassLoader(),
            new Class<?>[]{ ISecurityManager.class },
            (proxy, method, args) -> {
                if ("getUserInfo".equals(method.getName()))
                    return users.get(args[0]);
                throw new UnsupportedOperationException(method.getName());
            });

        loginService = new OshLoginService(secMgr);
    }


    @Test
    public void testCnPrefixWithoutClientCertIsRejected()
    {
        ServletRequest reqWithoutCert = mockRequest(Collections.emptyMap());

        assertNull("CN=admin without comma and without cert must return null",
            loginService.login("CN=admin", "wrong", reqWithoutCert));
        assertNull("CN=admin,O=ORNL without cert must return null",
            loginService.login("CN=admin,O=ORNL", "wrong", reqWithoutCert));
        assertNull("CN=admin,O=ORNL with null request must return null",
            loginService.login("CN=admin,O=ORNL", "wrong", null));
        assertNull("Non-X509Certificate[] attribute must be ignored",
            loginService.login("CN=admin,O=ORNL", "wrong",
                mockRequest(Map.of(OshLoginService.JAVAX_X509_CERT_ATTR, "CN=admin,O=ORNL"))));
    }


    @Test
    public void testCnPrefixWithMismatchedOrExpiredCertIsRejected()
    {
        X509Certificate bobCert = new StubX509Certificate("CN=bob,O=ORNL", false);
        ServletRequest reqWithBobCert = mockRequest(Map.of(
            OshLoginService.JAVAX_X509_CERT_ATTR, new X509Certificate[]{ bobCert }));

        assertNull("Client cert for bob must not authenticate username CN=admin,O=ORNL",
            loginService.login("CN=admin,O=ORNL", "wrong", reqWithBobCert));

        X509Certificate expiredAdminCert = new StubX509Certificate("CN=admin,O=ORNL", true);
        ServletRequest reqWithExpiredCert = mockRequest(Map.of(
            OshLoginService.JAVAX_X509_CERT_ATTR, new X509Certificate[]{ expiredAdminCert }));

        assertNull("Expired client cert must not authenticate",
            loginService.login("CN=admin,O=ORNL", "sig", reqWithExpiredCert));
    }


    @Test
    public void testVerifiedClientCertAuthenticatesMatchingUser()
    {
        X509Certificate adminCert = new StubX509Certificate("CN=admin,O=ORNL", false);

        ServletRequest javaxReq = mockRequest(Map.of(
            OshLoginService.JAVAX_X509_CERT_ATTR, new X509Certificate[]{ adminCert }));
        UserIdentity javaxIdentity = loginService.login("CN=admin,O=ORNL", "sig", javaxReq);
        assertNotNull("Valid javax X509 client cert must authenticate matching user", javaxIdentity);
        assertEquals("admin", javaxIdentity.getUserPrincipal().getName());

        ServletRequest jakartaReq = mockRequest(Map.of(
            OshLoginService.JAKARTA_X509_CERT_ATTR, new X509Certificate[]{ adminCert }));
        UserIdentity jakartaIdentity = loginService.login("CN=admin, O=ORNL", "sig", jakartaReq);
        assertNotNull("Valid jakarta X509 client cert with canonical DN match must authenticate", jakartaIdentity);
        assertEquals("admin", jakartaIdentity.getUserPrincipal().getName());
    }


    @Test
    public void testStandardPasswordAuthenticationStillWorks()
    {
        ServletRequest reqWithoutCert = mockRequest(Collections.emptyMap());

        UserIdentity ok = loginService.login("admin", "super-secret", reqWithoutCert);
        assertNotNull(ok);
        assertEquals("admin", ok.getUserPrincipal().getName());

        assertNull(loginService.login("admin", "wrong", reqWithoutCert));
        assertNull(loginService.login("admin", null, reqWithoutCert));
        assertNull(loginService.login("nonexistent", "super-secret", reqWithoutCert));
    }


    private static ServletRequest mockRequest(Map<String, Object> attrs)
    {
        return (ServletRequest)Proxy.newProxyInstance(
            ServletRequest.class.getClassLoader(),
            new Class<?>[]{ ServletRequest.class },
            (proxy, method, args) -> {
                if ("getAttribute".equals(method.getName()))
                    return attrs.get(args[0]);
                return null;
            });
    }


    private static class StubUserInfo implements IUserInfo
    {
        final String id;
        final String password;
        final Collection<String> roles;

        StubUserInfo(String id, String password, Collection<String> roles)
        {
            this.id = id;
            this.password = password;
            this.roles = roles;
        }

        @Override public String getId() { return id; }
        @Override public String getName() { return id; }
        @Override public String getDescription() { return null; }
        @Override public String getPassword() { return password; }
        @Override public Collection<String> getRoles() { return roles; }
        @Override public Map<String, Object> getAttributes() { return Collections.emptyMap(); }
        @Override public Collection<IPermissionPath> getAllowList() { return Collections.emptyList(); }
        @Override public Collection<IPermissionPath> getDenyList() { return Collections.emptyList(); }
    }


    private static class StubX509Certificate extends X509Certificate
    {
        private final X500Principal subject;
        private final boolean expired;

        StubX509Certificate(String dn, boolean expired)
        {
            this.subject = new X500Principal(dn);
            this.expired = expired;
        }

        @Override
        public void checkValidity() throws CertificateExpiredException
        {
            if (expired)
                throw new CertificateExpiredException("Certificate expired");
        }

        @Override
        public void checkValidity(Date date) throws CertificateExpiredException
        {
            checkValidity();
        }

        @Override
        public X500Principal getSubjectX500Principal()
        {
            return subject;
        }

        @Override
        @SuppressWarnings("deprecation")
        public Principal getSubjectDN()
        {
            return subject;
        }

        @Override public int getVersion() { return 3; }
        @Override public BigInteger getSerialNumber() { return BigInteger.ONE; }
        @Override @SuppressWarnings("deprecation") public Principal getIssuerDN() { return subject; }
        @Override public Date getNotBefore() { return new Date(0); }
        @Override public Date getNotAfter() { return new Date(Long.MAX_VALUE); }
        @Override public byte[] getTBSCertificate() { return new byte[0]; }
        @Override public byte[] getSignature() { return new byte[]{ 1, 2, 3, 4 }; }
        @Override public String getSigAlgName() { return "SHA256withRSA"; }
        @Override public String getSigAlgOID() { return "1.2.840.113549.1.1.11"; }
        @Override public byte[] getSigAlgParams() { return null; }
        @Override public boolean[] getIssuerUniqueID() { return null; }
        @Override public boolean[] getSubjectUniqueID() { return null; }
        @Override public boolean[] getKeyUsage() { return null; }
        @Override public int getBasicConstraints() { return -1; }
        @Override public byte[] getEncoded() { return new byte[0]; }
        @Override public void verify(PublicKey key) {}
        @Override public void verify(PublicKey key, String sigProvider) {}
        @Override public String toString() { return subject.getName(); }
        @Override public PublicKey getPublicKey() { return null; }
        @Override public boolean hasUnsupportedCriticalExtension() { return false; }
        @Override public Set<String> getCriticalExtensionOIDs() { return Collections.emptySet(); }
        @Override public Set<String> getNonCriticalExtensionOIDs() { return Collections.emptySet(); }
        @Override public byte[] getExtensionValue(String oid) { return null; }
    }
}
