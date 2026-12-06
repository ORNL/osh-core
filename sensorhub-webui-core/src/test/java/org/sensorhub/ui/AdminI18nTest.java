package org.sensorhub.ui;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;
import javax.servlet.http.Cookie;
import com.vaadin.server.VaadinRequest;
import org.junit.Test;
import org.sensorhub.api.module.ModuleConfig;
import org.sensorhub.impl.comm.TCPCommProviderConfig;
import org.sensorhub.impl.sensor.SensorSystemConfig;


public class AdminI18nTest
{
    private static final List<String> EXPECTED_LOCALE_CODES = List.of(
        "en", "es", "fr", "el", "zh", "hi", "ar", "bn", "pt", "ru", "ur"
    );
    private static final List<String> TRANSLATED_LOCALE_CODES = List.of(
        "es", "fr", "el", "zh", "hi", "ar", "bn", "pt", "ru", "ur"
    );
    private static final Pattern PLACEHOLDER_PATTERN = Pattern.compile("\\{\\d+\\}|%[sd]");


    @Test
    public void exposesAllElevenCanonicalLocalesWithNativeAutonyms()
    {
        List<Locale> supported = AdminI18n.getSupportedLocales();
        assertEquals(
            EXPECTED_LOCALE_CODES,
            supported.stream().map(Locale::getLanguage).collect(Collectors.toList()));

        assertEquals("English", AdminI18n.languageName(Locale.forLanguageTag("en")));
        assertEquals("Español", AdminI18n.languageName(Locale.forLanguageTag("es")));
        assertEquals("Français", AdminI18n.languageName(Locale.forLanguageTag("fr")));
        assertEquals("Ελληνικά", AdminI18n.languageName(Locale.forLanguageTag("el")));
        assertEquals("中文", AdminI18n.languageName(Locale.forLanguageTag("zh")));
        assertEquals("हिन्दी", AdminI18n.languageName(Locale.forLanguageTag("hi")));
        assertEquals("العربية", AdminI18n.languageName(Locale.forLanguageTag("ar")));
        assertEquals("বাংলা", AdminI18n.languageName(Locale.forLanguageTag("bn")));
        assertEquals("Português", AdminI18n.languageName(Locale.forLanguageTag("pt")));
        assertEquals("Русский", AdminI18n.languageName(Locale.forLanguageTag("ru")));
        assertEquals("اردو", AdminI18n.languageName(Locale.forLanguageTag("ur")));
    }


    @Test
    public void translatesAndInterpolatesMessagesAcrossAllElevenLocales()
    {
        assertEquals("Sensors", AdminI18n.tr(Locale.ENGLISH, "nav.sensors"));
        assertEquals("Sensores", AdminI18n.tr(Locale.forLanguageTag("es"), "nav.sensors"));
        assertEquals("Capteurs", AdminI18n.tr(Locale.FRENCH, "nav.sensors"));
        assertEquals("Αισθητήρες", AdminI18n.tr(Locale.forLanguageTag("el"), "nav.sensors"));
        assertEquals("传感器", AdminI18n.tr(Locale.forLanguageTag("zh"), "nav.sensors"));
        assertEquals("सेंसर", AdminI18n.tr(Locale.forLanguageTag("hi"), "nav.sensors"));
        assertEquals("المستشعرات", AdminI18n.tr(Locale.forLanguageTag("ar"), "nav.sensors"));
        assertEquals("সেন্সর", AdminI18n.tr(Locale.forLanguageTag("bn"), "nav.sensors"));
        assertEquals("Sensores", AdminI18n.tr(Locale.forLanguageTag("pt"), "nav.sensors"));
        assertEquals("Датчики", AdminI18n.tr(Locale.forLanguageTag("ru"), "nav.sensors"));
        assertEquals("سینسرز", AdminI18n.tr(Locale.forLanguageTag("ur"), "nav.sensors"));

        assertEquals("3 modules", AdminI18n.tr(Locale.ENGLISH, "status.modules", 3));
        assertEquals("3 módulos", AdminI18n.tr(Locale.forLanguageTag("es"), "status.modules", 3));
        assertEquals("Impossible d'arrêter Scanner", AdminI18n.tr(Locale.FRENCH, "error.moduleStop", "Scanner"));
        assertEquals("3 μονάδες", AdminI18n.tr(Locale.forLanguageTag("el"), "status.modules", 3));
        assertEquals("3 个模块", AdminI18n.tr(Locale.forLanguageTag("zh-CN"), "status.modules", 3));
        assertEquals("3 मॉड्यूल", AdminI18n.tr(Locale.forLanguageTag("hi-IN"), "status.modules", 3));
        assertEquals("3 وحدات", AdminI18n.tr(Locale.forLanguageTag("ar-SA"), "status.modules", 3));
        assertEquals("3টি মডিউল", AdminI18n.tr(Locale.forLanguageTag("bn-BD"), "status.modules", 3));
        assertEquals("3 módulos", AdminI18n.tr(Locale.forLanguageTag("pt-BR"), "status.modules", 3));
        assertEquals("3 модулей", AdminI18n.tr(Locale.forLanguageTag("ru-RU"), "status.modules", 3));
        assertEquals("3 ماڈیولز", AdminI18n.tr(Locale.forLanguageTag("ur-PK"), "status.modules", 3));
    }


    @Test
    public void normalizesRegionalLocalesAndFallsBackToEnglish()
    {
        assertEquals("es", AdminI18n.normalize(Locale.forLanguageTag("es-MX")).getLanguage());
        assertEquals("fr", AdminI18n.normalize(Locale.forLanguageTag("fr-CA")).getLanguage());
        assertEquals("el", AdminI18n.normalize(Locale.forLanguageTag("el-GR")).getLanguage());
        assertEquals("zh", AdminI18n.normalize(Locale.forLanguageTag("zh-CN")).getLanguage());
        assertEquals("zh", AdminI18n.normalize(Locale.forLanguageTag("zh-Hans")).getLanguage());
        assertEquals("zh", AdminI18n.normalize(Locale.forLanguageTag("zh-Hant-TW")).getLanguage());
        assertEquals("zh", AdminI18n.normalize(Locale.forLanguageTag("zh-cmn-Hans")).getLanguage());
        assertEquals("hi", AdminI18n.normalize(Locale.forLanguageTag("hi-IN")).getLanguage());
        assertEquals("ar", AdminI18n.normalize(Locale.forLanguageTag("ar-SA")).getLanguage());
        assertEquals("bn", AdminI18n.normalize(Locale.forLanguageTag("bn-BD")).getLanguage());
        assertEquals("pt", AdminI18n.normalize(Locale.forLanguageTag("pt-BR")).getLanguage());
        assertEquals("ru", AdminI18n.normalize(Locale.forLanguageTag("ru-RU")).getLanguage());
        assertEquals("ur", AdminI18n.normalize(Locale.forLanguageTag("ur-PK")).getLanguage());

        assertEquals("zh", AdminI18n.normalizeTag("zh_CN").getLanguage());
        assertEquals("zh", AdminI18n.normalizeTag("zh-Hans").getLanguage());
        assertEquals("pt", AdminI18n.normalizeTag("pt_BR").getLanguage());
        assertEquals("ar", AdminI18n.normalizeTag("\"ar-SA\"").getLanguage());
        assertEquals("ur", AdminI18n.normalizeTag("ur-PK").getLanguage());
        assertEquals(Locale.ENGLISH, AdminI18n.normalizeTag("de-DE"));
        assertEquals(Locale.ENGLISH, AdminI18n.normalizeTag(null));
        assertEquals(Locale.ENGLISH, AdminI18n.normalize(Locale.GERMAN));
        assertEquals("Sensors", AdminI18n.tr(Locale.GERMAN, "nav.sensors"));
    }


    @Test
    public void englishLookupDoesNotLeakJvmDefaultLocale()
    {
        Locale originalDefault = Locale.getDefault();
        try
        {
            Locale.setDefault(Locale.FRENCH);
            assertEquals("Sensors", AdminI18n.tr(Locale.ENGLISH, "nav.sensors"));
            assertEquals(
                "Module ID",
                AdminI18n.trConfig(Locale.ENGLISH, ModuleConfig.class, "id.label", "Fallback"));
        }
        finally
        {
            Locale.setDefault(originalDefault);
        }
    }


    @Test
    public void readsOshLanguageCookieFromHeaderAndCookieArray()
    {
        VaadinRequest headerReq = mockRequest(null, "foo=bar; osh-language=zh-Hans; theme=dark");
        assertEquals("zh", AdminI18n.readCookieLocale(headerReq).getLanguage());

        VaadinRequest quotedHeaderReq = mockRequest(null, "osh-language=\"ar-SA\"");
        assertEquals("ar", AdminI18n.readCookieLocale(quotedHeaderReq).getLanguage());

        VaadinRequest cookieArrayReq = mockRequest(
            new Cookie[] { new Cookie("other", "1"), new Cookie("osh-language", "ur_PK") },
            null);
        assertEquals("ur", AdminI18n.readCookieLocale(cookieArrayReq).getLanguage());

        VaadinRequest unsupportedReq = mockRequest(null, "osh-language=de-DE");
        assertNull(AdminI18n.readCookieLocale(unsupportedReq));
    }


    @Test
    public void detectsRtlAndGeneratesSafeDocumentScripts()
    {
        assertTrue(AdminI18n.isRtl(Locale.forLanguageTag("ar")));
        assertTrue(AdminI18n.isRtl(Locale.forLanguageTag("ar-SA")));
        assertTrue(AdminI18n.isRtl(Locale.forLanguageTag("ur")));
        assertTrue(AdminI18n.isRtl(Locale.forLanguageTag("ur-PK")));
        assertEquals("rtl", AdminI18n.textDirection(Locale.forLanguageTag("ar")));
        assertEquals("rtl", AdminI18n.textDirection(Locale.forLanguageTag("ur")));

        for (String ltrCode: List.of("en", "es", "fr", "el", "zh", "hi", "bn", "pt", "ru"))
        {
            Locale loc = Locale.forLanguageTag(ltrCode);
            assertFalse("Expected LTR for " + ltrCode, AdminI18n.isRtl(loc));
            assertEquals("ltr", AdminI18n.textDirection(loc));
        }

        assertEquals(
            "document.documentElement.lang='ar';document.documentElement.dir='ltr';document.documentElement.setAttribute('data-oscar-text-dir','rtl');",
            AdminI18n.buildDocumentLocaleScript(Locale.forLanguageTag("ar-SA")));
        assertEquals(
            "document.documentElement.lang='ur';document.documentElement.dir='ltr';document.documentElement.setAttribute('data-oscar-text-dir','rtl');",
            AdminI18n.buildDocumentLocaleScript(Locale.forLanguageTag("ur-PK")));
        assertEquals(
            "document.documentElement.lang='zh';document.documentElement.dir='ltr';document.documentElement.setAttribute('data-oscar-text-dir','ltr');",
            AdminI18n.buildDocumentLocaleScript(Locale.forLanguageTag("zh-CN")));
        assertEquals(
            "document.documentElement.lang='en';document.documentElement.dir='ltr';document.documentElement.setAttribute('data-oscar-text-dir','ltr');",
            AdminI18n.buildDocumentLocaleScript(Locale.GERMAN));

        String changeScript = AdminI18n.buildLanguageChangeScript(Locale.forLanguageTag("ar-SA"));
        assertTrue(changeScript.contains("localStorage.setItem('language','ar')"));
        assertTrue(changeScript.contains("osh-language=ar; Path=/; Max-Age=31536000; SameSite=Lax"));
        assertTrue(changeScript.contains("document.documentElement.lang='ar';"));
        assertTrue(changeScript.contains("document.documentElement.dir='ltr';"));
        assertTrue(changeScript.contains("document.documentElement.setAttribute('data-oscar-text-dir','rtl');"));
        assertTrue(changeScript.contains("window.location.reload();"));
    }


    @Test
    public void translatedAdminBundlesContainEveryEnglishKeyAndPlaceholder() throws Exception
    {
        assertTranslatedBundleComplete("/org/sensorhub/ui/i18n/AdminMessages");
    }


    @Test
    public void translatesConfigurationMetadataAndVerifiesAllElevenLocales() throws Exception
    {
        assertEquals(
            "ID del módulo",
            AdminI18n.trConfig(Locale.forLanguageTag("es"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "Emplacement fixe",
            AdminI18n.trConfig(Locale.FRENCH, SensorSystemConfig.class, "location.label", "Fixed Location"));
        assertEquals(
            "Untranslated",
            AdminI18n.trConfig(Locale.FRENCH, ModuleConfig.class, "missing.label", "Untranslated"));
        assertEquals(
            "Αναγνωριστικό μονάδας",
            AdminI18n.trConfig(Locale.forLanguageTag("el"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "模块 ID",
            AdminI18n.trConfig(Locale.forLanguageTag("zh-CN"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "मॉड्यूल ID",
            AdminI18n.trConfig(Locale.forLanguageTag("hi"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "معرّف الوحدة",
            AdminI18n.trConfig(Locale.forLanguageTag("ar"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "মডিউল ID",
            AdminI18n.trConfig(Locale.forLanguageTag("bn"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "ID do módulo",
            AdminI18n.trConfig(Locale.forLanguageTag("pt-BR"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "ID модуля",
            AdminI18n.trConfig(Locale.forLanguageTag("ru"), ModuleConfig.class, "id.label", "Module ID"));
        assertEquals(
            "ماڈیول ID",
            AdminI18n.trConfig(Locale.forLanguageTag("ur"), ModuleConfig.class, "id.label", "Module ID"));

        assertTranslatedBundleComplete("/org/sensorhub/api/comm/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/api/database/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/api/module/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/api/security/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/api/sensor/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/api/service/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/comm/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/database/system/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/datastore/view/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/module/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/security/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/sensor/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/service/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/service/consys/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/service/ogc/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/impl/system/i18n/ConfigMessages");
        assertTranslatedBundleComplete("/org/sensorhub/ui/i18n/ConfigMessages");
    }


    @Test
    public void commReadmeIsAvailableInAllElevenLocales() throws Exception
    {
        for (Locale locale: AdminI18n.getSupportedLocales())
        {
            try (InputStream input = ReadmePanel.openLocalizedReadme(TCPCommProviderConfig.class, locale))
            {
                assertNotNull("Missing comm README for locale " + locale, input);
                String text = new String(input.readAllBytes(), StandardCharsets.UTF_8);
                assertTrue("Empty comm README for locale " + locale, text.trim().length() > 20);
            }
        }
    }


    private void assertTranslatedBundleComplete(String basePath) throws Exception
    {
        Properties english = loadPropertiesAtPath(basePath + ".properties");
        for (String lang: TRANSLATED_LOCALE_CODES)
        {
            String path = basePath + "_" + lang + ".properties";
            Properties translated = loadPropertiesAtPath(path);
            assertEquals("Key mismatch in " + path, english.keySet(), translated.keySet());

            for (String key: english.stringPropertyNames())
            {
                String enVal = english.getProperty(key);
                String trVal = translated.getProperty(key);
                assertFalse("Blank value for " + key + " in " + path, trVal == null || trVal.isBlank());
                assertEquals(
                    "Placeholder mismatch for " + key + " in " + path,
                    extractPlaceholders(enVal),
                    extractPlaceholders(trVal));
            }
        }
    }


    private List<String> extractPlaceholders(String text)
    {
        Matcher matcher = PLACEHOLDER_PATTERN.matcher(text);
        java.util.ArrayList<String> placeholders = new java.util.ArrayList<>();
        while (matcher.find())
            placeholders.add(matcher.group());
        java.util.Collections.sort(placeholders);
        return placeholders;
    }


    private Properties loadPropertiesAtPath(String path) throws Exception
    {
        InputStream input = getClass().getResourceAsStream(path);
        assertNotNull("Missing resource " + path, input);

        Properties properties = new Properties();
        try (InputStreamReader reader = new InputStreamReader(input, StandardCharsets.UTF_8))
        {
            properties.load(reader);
        }
        return properties;
    }


    private VaadinRequest mockRequest(Cookie[] cookies, String cookieHeader)
    {
        return (VaadinRequest)Proxy.newProxyInstance(
            VaadinRequest.class.getClassLoader(),
            new Class<?>[] { VaadinRequest.class },
            (proxy, method, args) -> {
                if ("getCookies".equals(method.getName()))
                    return cookies;
                if ("getHeader".equals(method.getName()) && args != null && args.length == 1 && "Cookie".equals(args[0]))
                    return cookieHeader;
                return null;
            });
    }
}
