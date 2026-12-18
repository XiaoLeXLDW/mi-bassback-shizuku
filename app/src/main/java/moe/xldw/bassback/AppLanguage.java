package moe.xldw.bassback;

import android.app.Activity;
import android.app.LocaleManager;
import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;
import android.os.LocaleList;

final class AppLanguage {
    static final String[] TAGS = {"", "en", "zh-CN", "zh-TW"};

    private AppLanguage() {}

    static String[] options(Context context) {
        return new String[] { context.getString(R.string.system_language), "English", "简体中文", "繁體中文" };
    }

    static int current(Context context) {
        if (Build.VERSION.SDK_INT >= 33) {
            LocaleList locales = context.getSystemService(LocaleManager.class).getApplicationLocales();
            if (locales.isEmpty()) return 0;
            java.util.Locale locale = locales.get(0);
            if ("en".equals(locale.getLanguage())) return 1;
            if ("zh".equals(locale.getLanguage())) {
                return "Hant".equals(locale.getScript()) || "TW".equals(locale.getCountry()) ? 3 : 2;
            }
        } else {
            String tag = context.getSharedPreferences("language", Context.MODE_PRIVATE).getString("tag", "");
            for (int i = 1; i < TAGS.length; i++) if (TAGS[i].equals(tag)) return i;
        }
        return 0;
    }

    static void select(Activity activity, int index) {
        if (index == current(activity)) return;
        if (Build.VERSION.SDK_INT >= 33) {
            activity.getSystemService(LocaleManager.class)
                    .setApplicationLocales(LocaleList.forLanguageTags(TAGS[index]));
        } else {
            activity.getSharedPreferences("language", Context.MODE_PRIVATE).edit()
                    .putString("tag", TAGS[index]).apply();
            activity.recreate();
        }
    }

    static Context localized(Context base) {
        if (Build.VERSION.SDK_INT >= 33) return base;
        int index = current(base);
        if (index == 0) return base;
        Configuration override = new Configuration();
        override.setLocales(LocaleList.forLanguageTags(TAGS[index]));
        return base.createConfigurationContext(override);
    }
}
