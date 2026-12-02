package com.autopost.fb;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;

import org.junit.Test;

import java.util.Arrays;
import java.util.List;

/** Fast checks of the text-parsing logic (run on the computer, no phone needed). */
public class LogicTest {

    @Test
    public void parsesPostTimes() {
        assertEquals(Arrays.asList(8 * 60, 12 * 60 + 30, 19 * 60 + 45),
                Library.parseTimes("19:45, 8:00 12.30"));
        assertEquals(Arrays.asList(7 * 60), Library.parseTimes("7, 7:00, 25:00, abc"));
    }

    @Test
    public void groupLinks() {
        List<String> g = Store.groupLinks("12345\nfacebook.com/groups/abc\nhttps://www.facebook.com/groups/x/\n\n");
        assertEquals("https://www.facebook.com/groups/12345", g.get(0));
        assertEquals("https://facebook.com/groups/abc", g.get(1));
        assertEquals("https://www.facebook.com/groups/x/", g.get(2));
        assertEquals(3, g.size());
    }

    private static Stats.Earning e(String... texts) {
        return Stats.findEarning(Arrays.asList(texts));
    }

    @Test
    public void readsEarnings() {
        Stats.Earning a = e("Professional dashboard", "Approximate earnings", "Apr 12 - May 9", "$0.39");
        assertNotNull(a);
        assertEquals("$0.39", a.text);
        assertEquals(0.39, a.value, 1e-9);

        assertEquals(1234.56, e("Earnings", "Last 28 days", "US$1,234.56").value, 1e-9);
        assertEquals(1234.56, e("Estimated earnings", "1.234,56 €").value, 1e-9);
        assertEquals(12.3, e("Approximate earnings $12.30").value, 1e-9);
        assertEquals(25000, e("ប្រាក់ចំណូល", "25,000 ៛").value, 1e-9);
    }

    @Test
    public void ignoresNonEarnings() {
        assertNull(e("Followers", "1,200", "Views", "$ nothing"));
        // A long sentence in someone's post must not count as your earnings.
        assertNull(e("My total earnings this year were amazing, I made so much money from my shop", "$500"));
    }

    @Test
    public void dashboardDetection() {
        assertEquals(true, Stats.looksLikeDashboard(Arrays.asList("Professional dashboard", "x")));
        assertEquals(false, Stats.looksLikeDashboard(Arrays.asList("News Feed", "What's on your mind?")));
    }
}
