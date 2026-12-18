package moe.xldw.bassback;

import org.junit.Test;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import javax.xml.parsers.DocumentBuilderFactory;

import static org.junit.Assert.*;

public final class UiResourcesTest {
    private static final File RES = new File("src/main/res").isDirectory()
            ? new File("src/main/res") : new File("app/src/main/res");

    private Map<String, String> strings(String qualifier) throws Exception {
        NodeList nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new File(RES, "values" + qualifier + "/strings.xml")).getElementsByTagName("string");
        Map<String, String> text = new HashMap<>();
        for (int i = 0; i < nodes.getLength(); i++) {
            Element item = (Element) nodes.item(i);
            String value = item.getTextContent().trim();
            assertFalse(item.getAttribute("name"), value.isEmpty());
            assertNull(text.put(item.getAttribute("name"), value));
        }
        return text;
    }

    @Test public void localeNamesAndSimplifiedFallbackAreConsistent() throws Exception {
        assertEquals("BassBack", strings("").get("app_name"));
        assertEquals("低音回来", strings("-zh-rCN").get("app_name"));
        assertEquals("低音回來", strings("-zh-rTW").get("app_name"));
        assertEquals(strings("-zh"), strings("-zh-rCN"));
    }

    @Test public void everyLocaleNamesShizukuAndDistinguishesSleepingOutputFromStandby() throws Exception {
        for (String locale : new String[] {"", "-zh", "-zh-rCN", "-zh-rTW"}) {
            Map<String, String> text = strings(locale);
            assertEquals("Shizuku / Sui", text.get("shizuku"));
            assertTrue(text.get("hint_access").contains("Shizuku"));
            String sleeping = text.get("hint_output_sleep");
            assertNotNull(sleeping);
            assertNotEquals(text.get("hint_standby"), sleeping);
            assertNotEquals(text.get("hint_relay"), sleeping);
        }
    }

    @Test public void translatedResourcesRetainEveryFormattingArgument() throws Exception {
        Map<String, String> defaults = strings("");
        for (String locale : new String[] {"-zh", "-zh-rCN", "-zh-rTW"}) {
            Map<String, String> variant = strings(locale);
            assertEquals(locale, defaults.keySet(), variant.keySet());
            for (String key : defaults.keySet()) {
                assertEquals(locale + "/" + key, arguments(defaults.get(key)), arguments(variant.get(key)));
            }
        }
    }

    private static String arguments(String input) {
        Matcher matcher = Pattern.compile("%[0-9]+\\$[sd]").matcher(input);
        StringBuilder fields = new StringBuilder();
        while (matcher.find()) fields.append(matcher.group());
        return fields.toString();
    }
}
