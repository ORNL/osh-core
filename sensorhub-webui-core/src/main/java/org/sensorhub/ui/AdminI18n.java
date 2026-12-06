/***************************** BEGIN LICENSE BLOCK ***************************

 The contents of this file are subject to the Mozilla Public License, v. 2.0.
 If a copy of the MPL was not distributed with this file, You can obtain one
 at http://mozilla.org/MPL/2.0/.

 ******************************* END LICENSE BLOCK ***************************/

package org.sensorhub.ui;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.MissingResourceException;
import java.util.ResourceBundle;
import java.util.Set;
import javax.servlet.http.Cookie;
import com.vaadin.server.Page;
import com.vaadin.server.VaadinRequest;
import com.vaadin.server.VaadinSession;
import com.vaadin.ui.UI;


/**
 * Translation access for the server-rendered administration interface.
 */
public final class AdminI18n
{
    public static final String SESSION_LOCALE_ATTRIBUTE = "osh.admin.locale";
    public static final String LANGUAGE_COOKIE = "osh-language";
    private static final String BUNDLE_NAME = "org.sensorhub.ui.i18n.AdminMessages";
    private static final ResourceBundle.Control NO_FALLBACK_CONTROL =
        ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES);

    private static final Locale SPANISH = Locale.forLanguageTag("es");
    private static final Locale GREEK = Locale.forLanguageTag("el");
    private static final Locale CHINESE = Locale.forLanguageTag("zh");
    private static final Locale HINDI = Locale.forLanguageTag("hi");
    private static final Locale ARABIC = Locale.forLanguageTag("ar");
    private static final Locale BENGALI = Locale.forLanguageTag("bn");
    private static final Locale PORTUGUESE = Locale.forLanguageTag("pt");
    private static final Locale RUSSIAN = Locale.forLanguageTag("ru");
    private static final Locale URDU = Locale.forLanguageTag("ur");

    private static final List<Locale> SUPPORTED_LOCALES = List.of(
        Locale.ENGLISH,
        SPANISH,
        Locale.FRENCH,
        GREEK,
        CHINESE,
        HINDI,
        ARABIC,
        BENGALI,
        PORTUGUESE,
        RUSSIAN,
        URDU
    );

    private static final Map<String, String> LANGUAGE_NAMES = Map.ofEntries(
        Map.entry("en", "English"),
        Map.entry("es", "Español"),
        Map.entry("fr", "Français"),
        Map.entry("el", "Ελληνικά"),
        Map.entry("zh", "中文"),
        Map.entry("hi", "हिन्दी"),
        Map.entry("ar", "العربية"),
        Map.entry("bn", "বাংলা"),
        Map.entry("pt", "Português"),
        Map.entry("ru", "Русский"),
        Map.entry("ur", "اردو")
    );

    private static final Map<String, String> LANGUAGE_ALIASES = Map.of(
        "cmn", "zh",
        "arb", "ar"
    );

    private static final Set<String> RTL_LANGUAGES = Set.of("ar", "ur");


    private AdminI18n()
    {
    }


    public static List<Locale> getSupportedLocales()
    {
        return SUPPORTED_LOCALES;
    }


    public static Locale initializeLocale(UI ui, VaadinRequest request)
    {
        VaadinSession session = VaadinSession.getCurrent();
        Object savedLocale = session != null ? session.getAttribute(SESSION_LOCALE_ATTRIBUTE) : null;
        Locale cookieLocale = readCookieLocale(request);
        Locale requestedLocale = cookieLocale != null ? cookieLocale :
            savedLocale instanceof Locale ? (Locale)savedLocale :
            request != null ? request.getLocale() : null;
        Locale locale = normalize(requestedLocale);
        if (session != null)
            session.setAttribute(SESSION_LOCALE_ATTRIBUTE, locale);
        if (ui != null)
            ui.setLocale(locale);
        applyDocumentLocale(ui, locale);
        return locale;
    }


    static Locale readCookieLocale(VaadinRequest request)
    {
        if (request == null)
            return null;

        Cookie[] cookies = request.getCookies();
        if (cookies != null)
        {
            for (Cookie cookie: cookies)
            {
                if (cookie != null && LANGUAGE_COOKIE.equals(cookie.getName()))
                {
                    Locale matched = matchTag(cookie.getValue());
                    if (matched != null)
                        return matched;
                }
            }
        }

        String cookieHeader = request.getHeader("Cookie");
        if (cookieHeader == null)
            return null;

        for (String cookie: cookieHeader.split(";"))
        {
            String[] parts = cookie.trim().split("=", 2);
            if (parts.length == 2 && LANGUAGE_COOKIE.equals(parts[0].trim()))
            {
                Locale matched = matchTag(parts[1]);
                if (matched != null)
                    return matched;
            }
        }

        return null;
    }


    public static void saveLocale(UI ui, Locale locale)
    {
        Locale normalizedLocale = normalize(locale);
        VaadinSession session = VaadinSession.getCurrent();
        if (session != null)
            session.setAttribute(SESSION_LOCALE_ATTRIBUTE, normalizedLocale);
        if (ui != null)
            ui.setLocale(normalizedLocale);
        applyDocumentLocale(ui, normalizedLocale);
    }


    public static Locale normalize(Locale locale)
    {
        Locale matched = matchSupportedLocale(locale);
        return matched != null ? matched : Locale.ENGLISH;
    }


    public static Locale normalizeTag(String languageTag)
    {
        Locale matched = matchTag(languageTag);
        return matched != null ? matched : Locale.ENGLISH;
    }


    static Locale matchTag(String languageTag)
    {
        if (languageTag == null)
            return null;

        String cleaned = languageTag.trim();
        if (cleaned.length() >= 2 && cleaned.startsWith("\"") && cleaned.endsWith("\""))
            cleaned = cleaned.substring(1, cleaned.length() - 1).trim();
        if (cleaned.isEmpty())
            return null;

        cleaned = cleaned.replace('_', '-');

        int dash = cleaned.indexOf('-');
        String primary = dash > 0 ? cleaned.substring(0, dash) : cleaned;
        Locale matched = matchLanguageCode(primary);
        if (matched != null)
            return matched;

        return matchSupportedLocale(Locale.forLanguageTag(cleaned));
    }


    private static Locale matchSupportedLocale(Locale locale)
    {
        if (locale == null)
            return null;

        return matchLanguageCode(locale.getLanguage());
    }


    private static Locale matchLanguageCode(String language)
    {
        if (language == null || language.isEmpty())
            return null;

        String lower = language.toLowerCase(Locale.ROOT);
        String canonical = LANGUAGE_ALIASES.getOrDefault(lower, lower);
        for (Locale supportedLocale: SUPPORTED_LOCALES)
        {
            if (supportedLocale.getLanguage().equals(canonical))
                return supportedLocale;
        }

        return null;
    }


    public static boolean isRtl(Locale locale)
    {
        return RTL_LANGUAGES.contains(normalize(locale).getLanguage());
    }


    public static String textDirection(Locale locale)
    {
        return isRtl(locale) ? "rtl" : "ltr";
    }


    /**
     * Generates the client-side locale initialization snippet for Vaadin 7 UIs.
     * Vaadin 7's legacy absolute-pixel HorizontalSplitPanel and top-bar geometry assume an LTR
     * document shell (forcing {@code <html dir="rtl">} causes the splitter and Apply Changes button
     * to collide), so we keep {@code document.documentElement.dir='ltr'} on the Vaadin chrome while
     * recording the semantic script direction in {@code data-oscar-text-dir} for prose panels such
     * as {@link ReadmePanel}.
     */
    static String buildDocumentLocaleScript(Locale locale)
    {
        Locale normalizedLocale = normalize(locale);
        return "document.documentElement.lang='" + normalizedLocale.getLanguage() + "';" +
            "document.documentElement.dir='ltr';" +
            "document.documentElement.setAttribute('data-oscar-text-dir','" + textDirection(normalizedLocale) + "');";
    }


    static String buildLanguageChangeScript(Locale locale)
    {
        Locale normalizedLocale = normalize(locale);
        String lang = normalizedLocale.getLanguage();
        String dir = textDirection(normalizedLocale);
        return "try{localStorage.setItem('language','" + lang + "');}catch(e){}" +
            "document.cookie='" + LANGUAGE_COOKIE + "=" + lang +
            "; Path=/; Max-Age=31536000; SameSite=Lax'+(window.location.protocol==='https:'?'; Secure':'');" +
            "document.documentElement.lang='" + lang + "';" +
            "document.documentElement.dir='ltr';" +
            "document.documentElement.setAttribute('data-oscar-text-dir','" + dir + "');" +
            "window.location.reload();";
    }


    static void applyDocumentLocale(UI ui, Locale locale)
    {
        if (ui == null)
            return;

        Page page = ui.getPage();
        if (page != null && page.getJavaScript() != null)
            page.getJavaScript().execute(buildDocumentLocaleScript(locale));
    }


    public static String languageName(Locale locale)
    {
        Locale normalizedLocale = normalize(locale);
        return LANGUAGE_NAMES.getOrDefault(
            normalizedLocale.getLanguage(),
            normalizedLocale.getDisplayLanguage(normalizedLocale));
    }


    public static String tr(String key, Object... args)
    {
        return tr(getCurrentLocale(), key, args);
    }


    public static String tr(Locale locale, String key, Object... args)
    {
        Locale normalizedLocale = normalize(locale);

        try
        {
            ResourceBundle bundle = ResourceBundle.getBundle(BUNDLE_NAME, normalizedLocale, NO_FALLBACK_CONTROL);
            String message = bundle.getString(key);
            if (args != null)
            {
                for (int i = 0; i < args.length; i++)
                    message = message.replace("{" + i + "}", String.valueOf(args[i]));
            }
            return message;
        }
        catch (MissingResourceException e)
        {
            return key;
        }
    }


    /**
     * Translates configuration metadata stored beside the configuration class.
     * Bundles follow the convention {@code <config-package>.i18n.ConfigMessages}
     * and keys are prefixed with the class name, including enclosing classes.
     */
    public static String trConfig(Class<?> configClass, String keySuffix, String fallback)
    {
        return trConfig(getCurrentLocale(), configClass, keySuffix, fallback);
    }


    public static String trConfig(Locale locale, Class<?> configClass, String keySuffix, String fallback)
    {
        if (configClass == null || keySuffix == null)
            return fallback;

        Package configPackage = configClass.getPackage();
        if (configPackage == null)
            return fallback;

        String packageName = configPackage.getName();
        String bundleName = packageName + ".i18n.ConfigMessages";
        String relativeClassName = configClass.getName()
            .substring(packageName.length() + 1)
            .replace('$', '.');
        String key = relativeClassName + "." + keySuffix;

        try
        {
            ResourceBundle bundle = ResourceBundle.getBundle(
                bundleName,
                normalize(locale),
                configClass.getClassLoader(),
                NO_FALLBACK_CONTROL);
            return bundle.containsKey(key) ? bundle.getString(key) : fallback;
        }
        catch (MissingResourceException e)
        {
            return fallback;
        }
    }


    public static Locale getCurrentLocale()
    {
        UI ui = UI.getCurrent();
        Locale locale = ui != null ? normalize(ui.getLocale()) : null;
        VaadinSession session = VaadinSession.getCurrent();
        if (locale == null && session != null)
        {
            Object savedLocale = session.getAttribute(SESSION_LOCALE_ATTRIBUTE);
            if (savedLocale instanceof Locale)
                locale = normalize((Locale)savedLocale);
        }

        return locale != null ? locale : Locale.ENGLISH;
    }
}
