package moe.xldw.bassback;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;

import static org.junit.Assert.*;

public final class AppListTest {
    private final AppList.Entry video = new AppList.Entry("com.xingin.xhs", "小红书", true);
    private final AppList.Entry music = new AppList.Entry("com.some.music", "A Music", true);
    private final AppList.Entry game = new AppList.Entry("com.game.app", "A Music", true);
    private final List<AppList.Entry> all = Arrays.asList(music, video, game);

    @Test public void installedSocialAppsAppearFirstAndSameLabelsKeepDistinctPackages() {
        AppList.sort(all, Locale.ENGLISH);
        assertEquals(Arrays.asList(video, game, music), all);
    }

    @Test public void inaccessibleSavedPackagesAreRemovableButNeverRecommended() {
        AppList.Entry missing = new AppList.Entry("com.tencent.mm", "Unavailable", false);
        assertFalse(missing.common);
        assertTrue(AppList.matching(Arrays.asList(missing), "tencent").contains(missing));
    }

    @Test public void searchAcceptsLocalizedNamesAndCaseInsensitivePackages() {
        assertEquals(Arrays.asList(video), AppList.matching(all, "红书"));
        assertEquals(Arrays.asList(video), AppList.matching(all, "  XINGIN.XHS "));
        assertEquals(Arrays.asList(music, game), AppList.matching(all, "music"));
    }

    @Test public void clearingSearchRestoresAllEntriesWithoutChangingOrdering() {
        assertTrue(AppList.matching(all, "unmatched").isEmpty());
        assertEquals(Arrays.asList(music, video, game), AppList.matching(all, " "));
    }
}
