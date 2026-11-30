/***************************** BEGIN LICENSE BLOCK ***************************

The contents of this file are subject to the Mozilla Public License, v. 2.0.
If a copy of the MPL was not distributed with this file, You can obtain one
at http://mozilla.org/MPL/2.0/.

Software distributed under the License is distributed on an "AS IS" basis,
WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
for the specific language governing rights and limitations under the License.
 
Copyright (C) 2012-2016 Sensia Software LLC. All Rights Reserved.
 
******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.impl.service;

import java.security.Principal;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import javax.naming.InvalidNameException;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import javax.security.auth.Subject;
import javax.security.auth.x500.X500Principal;
import javax.servlet.ServletRequest;
import org.eclipse.jetty.security.DefaultIdentityService;
import org.eclipse.jetty.security.IdentityService;
import org.eclipse.jetty.security.LoginService;
import org.eclipse.jetty.server.UserIdentity;
import org.eclipse.jetty.util.security.Credential;
import org.sensorhub.api.security.ISecurityManager;
import org.sensorhub.api.security.IUserInfo;


public class OshLoginService implements LoginService
{
    static final String JAVAX_X509_CERT_ATTR = "javax.servlet.request.X509Certificate";
    static final String JAKARTA_X509_CERT_ATTR = "jakarta.servlet.request.X509Certificate";

    final ISecurityManager securityManager;
    IdentityService identityService = new DefaultIdentityService();
    
    
    public static class UserPrincipal implements Principal
    {
        private final IUserInfo user;
        
        public UserPrincipal(IUserInfo user)
        {
            this.user = user;
        }
        
        @Override
        public String getName()
        {
            return user.getId();
        }
        
        @Override
        public String toString()
        {
            return getName();
        }
    }
    
    
    public static class RolePrincipal implements Principal
    {
        private final String _roleName;
        
        public RolePrincipal(String name)
        {
            _roleName=name;
        }
        
        @Override
        public String getName()
        {
            return _roleName;
        }
    }
    
    
    public OshLoginService(ISecurityManager securityManager)
    {
        this.securityManager = securityManager;
    }
    
    
    @Override
    public IdentityService getIdentityService()
    {
        return identityService;
    }


    @Override
    public String getName()
    {
        return "OpenSensorHub: Authentication Required";
    }


    @Override
    public UserIdentity login(String username, Object credentials, ServletRequest request)
    {
        if (username == null)
            return null;

        String certUserId = resolveVerifiedClientCertUsername(request, username);
        if (certUserId != null)
        {
            IUserInfo user = securityManager.getUserInfo(certUserId);
            if (user == null)
                return null;
            return createUserIdentity(user, credentials);
        }

        IUserInfo user = securityManager.getUserInfo(username);
        if (user == null)
            return null;

        String storedPassword = user.getPassword();
        if (storedPassword == null || storedPassword.isEmpty() || credentials == null)
            return null;

        Credential storedCredential = Credential.getCredential(storedPassword);
        if (storedCredential != null && storedCredential.check(credentials))
            return createUserIdentity(user, credentials);

        return null;
    }


    /**
     * Only accepts X.509 client-certificate identity when the servlet container has
     * attached a verified {@link X509Certificate} chain to the request and the leaf
     * certificate's subject DN matches the presented username. Never trusts a plain
     * {@code "CN=..."} username string from BASIC/DIGEST/FORM/EXTERNAL callers.
     */
    private String resolveVerifiedClientCertUsername(ServletRequest request, String username)
    {
        if (request == null)
            return null;

        X509Certificate leaf = extractLeafClientCertificate(request);
        if (leaf == null)
            return null;

        try
        {
            leaf.checkValidity();
        }
        catch (CertificateException e)
        {
            return null;
        }

        X500Principal subject = leaf.getSubjectX500Principal();
        if (subject == null || !matchesCertificateSubject(username, leaf, subject))
            return null;

        return extractCommonName(subject);
    }


    private static X509Certificate extractLeafClientCertificate(ServletRequest request)
    {
        Object attr = request.getAttribute(JAKARTA_X509_CERT_ATTR);
        if (attr == null)
            attr = request.getAttribute(JAVAX_X509_CERT_ATTR);

        if (!(attr instanceof X509Certificate[]))
            return null;

        X509Certificate[] certs = (X509Certificate[])attr;
        if (certs.length == 0 || certs[0] == null)
            return null;

        return certs[0];
    }


    @SuppressWarnings("deprecation")
    private static boolean matchesCertificateSubject(String username, X509Certificate leaf, X500Principal subject)
    {
        if (username.equals(subject.getName()) || username.equals(subject.getName(X500Principal.RFC1779)))
            return true;

        Principal legacySubject = leaf.getSubjectDN();
        if (legacySubject != null && username.equals(legacySubject.getName()))
            return true;

        try
        {
            return new X500Principal(username).equals(subject);
        }
        catch (IllegalArgumentException e)
        {
            return false;
        }
    }


    private static String extractCommonName(X500Principal subject)
    {
        try
        {
            LdapName ldapDN = new LdapName(subject.getName(X500Principal.RFC2253));
            String commonName = null;
            for (Rdn rdn : ldapDN.getRdns())
            {
                if ("CN".equalsIgnoreCase(rdn.getType()))
                {
                    Object val = rdn.getValue();
                    if (val == null)
                        return null;
                    String cn = val.toString().trim();
                    if (cn.isEmpty())
                        return null;
                    if (commonName != null && !commonName.equals(cn))
                        return null;
                    commonName = cn;
                }
            }
            return commonName;
        }
        catch (InvalidNameException e)
        {
            return null;
        }
    }
    
    
    protected UserIdentity createUserIdentity(final IUserInfo user, Object credential)
    {
        Principal principal = new UserPrincipal(user);
        Subject subject = new Subject();
        subject.getPrincipals().add(principal);
        subject.getPrivateCredentials().add(credential);
        subject.setReadOnly();
        
        String[] roles = user.getRoles().toArray(new String[0]);
        UserIdentity identity = identityService.newUserIdentity(subject, principal, roles);
        return identity;
    }


    @Override
    public void logout(UserIdentity user)
    {
    }


    @Override
    public void setIdentityService(IdentityService identityService)
    {
        this.identityService = identityService;
    }


    @Override
    public boolean validate(UserIdentity user)
    {
        return true;
    }

}
