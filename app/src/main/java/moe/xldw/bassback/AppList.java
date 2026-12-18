package moe.xldw.bassback;

import java.text.Collator;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

final class AppList {
    private static final Set<String> COMMON = new HashSet<>(Arrays.asList(
            "com.xingin.xhs", "com.ss.android.ugc.aweme", "com.ss.android.ugc.aweme.lite",
            "com.smile.gifmaker", "com.kuaishou.nebula", "tv.danmaku.bili", "com.tencent.mm",
            "com.tencent.mobileqq", "com.sina.weibo", "com.zhiliaoapp.musically",
            "com.instagram.android", "com.google.android.youtube"));

    private AppList() {}

    static final class Entry {
        final String name;
        final String label;
        final boolean common;
        private final String search;

        Entry(String name, String label, boolean installed) {
            this.name = name;
            this.label = label;
            this.common = installed && COMMON.contains(name);
            this.search = (name + "\n" + label).toLowerCase(Locale.ROOT);
        }
    }

    static void sort(List<Entry> entries, Locale locale) {
        Collator order = Collator.getInstance(locale);
        entries.sort((a, b) -> {
            if (a.common != b.common) return a.common ? -1 : 1;
            int comparison = order.compare(a.label, b.label);
            return comparison == 0 ? a.name.compareTo(b.name) : comparison;
        });
    }

    static List<Entry> matching(List<Entry> entries, String query) {
        String text = query.trim().toLowerCase(Locale.ROOT);
        List<Entry> result = new ArrayList<>();
        for (Entry item : entries) if (item.search.contains(text)) result.add(item);
        return result;
    }
}
