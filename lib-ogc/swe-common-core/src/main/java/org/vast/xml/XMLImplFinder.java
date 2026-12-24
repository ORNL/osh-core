/***************************** BEGIN LICENSE BLOCK ***************************

 The contents of this file are subject to the Mozilla Public License Version
 1.1 (the "License"); you may not use this file except in compliance with
 the License. You may obtain a copy of the License at
 http://www.mozilla.org/MPL/MPL-1.1.html
 
 Software distributed under the License is distributed on an "AS IS" basis,
 WITHOUT WARRANTY OF ANY KIND, either express or implied. See the License
 for the specific language governing rights and limitations under the License.
 
 The Original Code is the "SensorML DataProcessing Engine".
 
 The Initial Developer of the Original Code is Sensia Software LLC.
 Portions created by the Initial Developer are Copyright (C) 2014
 the Initial Developer. All Rights Reserved.
 
 Please Contact Alexandre Robin or
 Mike Botts <mike.botts@botts-inc.net> for more information.
 
 Contributor(s): 
    Alexandre Robin
 
******************************* END LICENSE BLOCK ***************************/

package org.vast.xml;

import javax.xml.XMLConstants;
import javax.xml.stream.XMLInputFactory;
import javax.xml.stream.XMLOutputFactory;
import javax.xml.stream.XMLStreamException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.w3c.dom.DOMImplementation;
import org.w3c.dom.bootstrap.DOMImplementationRegistry;


/**
 * <p>
 * Helper class to manage what XML implementations are used
 * </p>
 *
 * @author Alex Robin
 * @since Jan 23, 2015
 */
public class XMLImplFinder
{
    static final Logger log = LoggerFactory.getLogger(XMLImplFinder.class);
    static DOMImplementation domImplementation;
    static XMLInputFactory staxInputFactory;
    static XMLOutputFactory staxOutputFactory;


    private XMLImplFinder()
    {
        // prevent instantiation
    }


    /**
     * @return the DOMImplementation, either LS or XML 1.0.
     * If neither was found, or if the DOMImplementationRegistry class is not available,
     * i.e., on Android, null is returned.
     */
    public static DOMImplementation getDOMImplementation()
    {
        if (domImplementation != null)
            return domImplementation;

        domImplementation = getLSImplementation();
        if (domImplementation == null)
            domImplementation = getFallbackImplementation();

        return domImplementation;
    }
    
    
    public static void setDOMImplementation(DOMImplementation domImpl)
    {
        domImplementation = domImpl;
    }
    
    
    public static XMLInputFactory getStaxInputFactory()
    {
        if (staxInputFactory != null)
            return staxInputFactory;
        
        XMLInputFactory fac = XMLInputFactory.newInstance();
        configureSecureStaxInputFactory(fac);
        return fac;
    }


    /**
     * Hardens a StAX {@link XMLInputFactory} against XXE and DTD expansion attacks
     * by disabling DTDs, external entity resolution, and external schema/DTD access.
     */
    public static void configureSecureStaxInputFactory(XMLInputFactory fac)
    {
        if (fac == null)
            return;

        try
        {
            fac.setProperty(XMLInputFactory.SUPPORT_DTD, Boolean.FALSE);
        }
        catch (IllegalArgumentException e)
        {
            log.debug("StAX property {} not supported by {}", XMLInputFactory.SUPPORT_DTD, fac.getClass().getName());
        }
        try
        {
            fac.setProperty(XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, Boolean.FALSE);
        }
        catch (IllegalArgumentException e)
        {
            log.debug("StAX property {} not supported by {}", XMLInputFactory.IS_SUPPORTING_EXTERNAL_ENTITIES, fac.getClass().getName());
        }
        setStaxPropertySafely(fac, XMLConstants.ACCESS_EXTERNAL_DTD, "");
        setStaxPropertySafely(fac, XMLConstants.ACCESS_EXTERNAL_SCHEMA, "");
        try
        {
            fac.setXMLResolver((publicID, systemID, baseURI, namespace) -> {
                throw new XMLStreamException("External XML entity resolution is disabled");
            });
        }
        catch (IllegalArgumentException e)
        {
            log.debug("XMLResolver property not supported by StAX factory {}", fac.getClass().getName());
        }
    }


    private static void setStaxPropertySafely(XMLInputFactory fac, String property, Object value)
    {
        try
        {
            fac.setProperty(property, value);
        }
        catch (IllegalArgumentException e)
        {
            log.debug("StAX property {} not supported by {}", property, fac.getClass().getName());
        }
    }
    
    
    public static void setStaxInputFactory(XMLInputFactory inputFactory)
    {
        configureSecureStaxInputFactory(inputFactory);
        staxInputFactory = inputFactory;
    }
    
    
    public static XMLOutputFactory getStaxOutputFactory()
    {
        if (staxOutputFactory != null)
            return staxOutputFactory;
        
        return XMLOutputFactory.newInstance();
    }
    
    
    public static void setStaxOutputFactory(XMLOutputFactory outputFactory)
    {
        staxOutputFactory = outputFactory;
    }


    /**
     * Get DOMImplementation that supports LS (Load/Save) module
     *
     * @return DOMImplementationLS or null if not found
     */
    private static DOMImplementation getLSImplementation()
    {
        try
        {
            DOMImplementationRegistry registry = DOMImplementationRegistry.newInstance();
            return registry.getDOMImplementation("LS");
        }
        catch (Exception e)
        {
            return null;
        }
    }


    /**
     * Get a DOMImplementation that supports XML 1.0
     *
     * @return DOMImplementation or null if not found
     */
    private static DOMImplementation getFallbackImplementation()
    {
        try
        {
            DOMImplementationRegistry registry = DOMImplementationRegistry.newInstance();
            return registry.getDOMImplementation("XML 1.0");
        }
        catch (Exception e)
        {
            return null;
        }
    }
}
